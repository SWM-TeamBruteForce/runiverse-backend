#!/usr/bin/env python3
"""합친 회차(SC10 → 회복 → SC9) 원시 CSV를 PREREG 「판정 방식」의 창으로 잘라 판정 입력값을 낸다.

사용: python3 combined.py --csv raw.csv.gz --meta meta.env [--integrity integrity.txt] [--out 폴더]
  raw.csv.gz · meta.env는 scripts/run-combined.sh가 남긴 것, integrity.txt는 sql/integrity-v2.sql의 출력이다.
  결과: <out>/report.txt(사람이 읽는 보고) · <out>/analysis.json(모든 숫자). out 기본값은 CSV가 있는 폴더.

창은 표본의 phase 태그(보낸 시각 기준)로 가른다. phase 태그가 없는 dropped_iterations만
meta의 START로 일정을 다시 계산해 시각으로 가른다. 백분위는 k6와 같은 선형 보간이다.
판정 낱말은 내지 않는다 — 회차 하나의 입력값만 내고, 3회차 판정은 RESULTS에서 한다.
서버 지표(수집 공백 · room.dropped · Hikari · Tomcat)는 Prometheus 몫이라 '외부'로 적는다.
"""

import argparse
import csv
import gzip
import json
import math
import os
import sys
from collections import defaultdict
from datetime import datetime

# L60 창 — 무효 규칙의 dropped_iterations 대상(발생기 건강, W1 · W2 포함)
L60_WINDOWS = ['pre_spike', 'recovery', 'pre_burst', 'w1', 'w2']
# SC9 유효 조건의 REST 오류는 몰림 전까지만 본다 — W1 · W2 오류는 K-SC9-2 기준 몫이라 넣으면 실패가 무효로 바뀐다
SC9_VALIDITY_WINDOWS = ['pre_spike', 'recovery', 'pre_burst']
REPORT_ONLY_WINDOWS = ['ramp', 'overload']
PHASE_ORDER = ['connect', 'runners_only', 'pre_spike', 'ramp', 'overload', 'recovery', 'pre_burst',
               'w1', 'w2', 'after']
P95_MIN_SAMPLES = 400  # 규칙 18
FINISH_ERROR_CODES = ['INTERNAL_SERVER_ERROR', 'RUNNING_TRACK_UNAVAILABLE']


def percentile(values, pct):
    """k6 TrendSink와 같은 선형 보간 — summary.json과 같은 값이 나와야 한다."""
    if not values:
        return None
    s = sorted(values)
    if pct >= 100:
        return s[-1]
    i = pct / 100.0 * (len(s) - 1)
    lo, hi = s[int(math.floor(i))], s[int(math.ceil(i))]
    return lo + (hi - lo) * (i - math.floor(i))


def ratio(a, b):
    return None if a is None or not b else a / b


def parse_iso_ms(text):
    return int(datetime.fromisoformat(text.replace('Z', '+00:00')).timestamp() * 1000)


def read_meta(path):
    meta = {}
    with open(path, encoding='utf-8') as f:
        for line in f:
            line = line.rstrip('\n')
            if '=' in line:
                key, value = line.split('=', 1)
                meta[key] = value
    return meta


def schedule(meta):
    """combined.js의 SEC와 같은 일정 — 창 이름 → [시작, 끝) 절대 ms."""
    scale = float(meta.get('TIME_SCALE') or 1)
    extra = float(meta.get('RECOVERY_EXTRA_MIN') or 0)
    l60 = float(meta['L60'])
    start = parse_iso_ms(meta['START'])

    def m(minutes):
        return minutes * 60 * scale

    t0 = m(24 + extra)
    w1 = max(30, math.ceil(400 / l60)) * scale
    bounds = [
        ('connect', 0, m(4)), ('runners_only', m(4), m(7)), ('pre_spike', m(7), m(12)),
        ('ramp', m(12), m(13)), ('overload', m(13), m(15)), ('recovery', m(15), m(19 + extra)),
        ('pre_burst', m(19 + extra), t0), ('w1', t0, t0 + w1), ('w2', t0 + w1, t0 + 180 * scale),
        ('after', t0 + 180 * scale, t0 + m(10)),
    ]
    windows = {name: (start + a * 1000, start + b * 1000) for name, a, b in bounds}
    return {'start_ms': start, 't0_ms': start + t0 * 1000, 'w1_sec': w1, 'scale': scale,
            'windows': windows}


def phase_by_time(sched, ts):
    for name, (a, b) in sched['windows'].items():
        if a <= ts < b:
            return name
    return 'before' if ts < sched['start_ms'] else 'end'


def parse_tags(extra):
    tags = {}
    if extra:
        for part in extra.split('&'):
            if '=' in part:
                k, v = part.split('=', 1)
                tags[k] = v
    return tags


class Data:
    def __init__(self):
        self.rest = defaultdict(list)          # phase → [(보낸 시각 ms, 지연 ms, api_group, status)]
        self.probe_failed = defaultdict(int)   # (probe, host, phase)
        self.probe_count = defaultdict(int)    # (probe, host, phase)
        self.batch_rtt = defaultdict(list)     # (lane, phase)
        self.batch_sent = defaultdict(int)
        self.batch_missed = defaultdict(int)
        self.ws_errors = defaultdict(int)      # (lane, phase, code, source)
        self.unexpected_close = defaultdict(int)  # (lane, phase)
        self.handshake = defaultdict(int)      # (lane, phase, code)
        self.start_rtt = defaultdict(list)     # (lane, phase)
        self.start_failed = defaultdict(int)   # (lane, phase, code)
        self.start_timeout = defaultdict(int)  # (lane, phase)
        self.early_finish = 0
        self.finish_rates = defaultdict(list)  # 정의 → [0/1]
        self.finish_ack_ms = []
        self.finish_first_sent = []            # T0 기준 첫 전송 ms
        self.finish_fail = defaultdict(int)    # cause
        self.finish_attempts = 0
        self.finish_acked_users = set()
        self.dropped = []                      # (scenario, ts)
        self.rows = 0


def load_csv(path):
    d = Data()
    opener = gzip.open if path.endswith('.gz') else open
    with opener(path, 'rt', encoding='utf-8', newline='') as f:
        for row in csv.DictReader(f):
            d.rows += 1
            name = row['metric_name']
            if name in ('data_sent', 'data_received', 'iterations', 'iteration_duration', 'vus', 'vus_max',
                        'http_req_blocked', 'http_req_connecting', 'http_req_tls_handshaking',
                        'http_req_sending', 'http_req_waiting', 'http_req_receiving', 'http_reqs',
                        'http_req_failed', 'checks'):
                continue
            ts = int(float(row['timestamp']))
            value = float(row['metric_value'])
            tags = parse_tags(row.get('extra_tags', ''))
            phase = tags.get('phase', '')
            lane = tags.get('lane', '')
            if name == 'http_req_duration':
                if 'api_group' in tags:
                    d.rest[phase].append((ts - value, value, tags['api_group'], row.get('status', '')))
            elif name == 'v2_probe_ms':
                d.probe_count[(tags.get('probe', ''), tags.get('host', ''), phase)] += 1
            elif name == 'v2_probe_failed':
                d.probe_failed[(tags.get('probe', ''), tags.get('host', ''), phase)] += int(value)
            elif name == 'v2_batch_rtt':
                d.batch_rtt[(lane, phase)].append(value)
            elif name == 'v2_batch_sent':
                d.batch_sent[(lane, phase)] += int(value)
            elif name == 'v2_batch_missed':
                d.batch_missed[(lane, phase)] += int(value)
            elif name == 'v2_ws_errors':
                d.ws_errors[(lane, phase, tags.get('code', ''), tags.get('source', ''))] += int(value)
            elif name == 'v2_unexpected_close':
                d.unexpected_close[(lane, phase)] += int(value)
            elif name == 'v2_handshake_status':
                d.handshake[(lane, phase, tags.get('code', ''))] += int(value)
            elif name == 'v2_start_rtt':
                d.start_rtt[(lane, phase)].append(value)
            elif name == 'v2_start_failed':
                d.start_failed[(lane, phase, tags.get('code', ''))] += int(value)
            elif name == 'v2_start_timeout':
                d.start_timeout[(lane, phase)] += int(value)
            elif name == 'v2_finish_first_sent_ms':
                d.finish_first_sent.append(value)
            elif name == 'v2_early_finish':
                d.early_finish += int(value)
            elif name in ('v2_finish_within_10s', 'v2_finish_run14', 'v2_finish_within_60s'):
                d.finish_rates[name].append(value)
            elif name == 'v2_finish_ack_ms':
                d.finish_ack_ms.append(value)
            elif name == 'v2_finish_fail':
                d.finish_fail[tags.get('cause', '')] += int(value)
            elif name == 'v2_finish_attempts':
                d.finish_attempts += int(value)
            elif name == 'v2_finish_acked':
                d.finish_acked_users.add(tags.get('user', ''))
            elif name == 'dropped_iterations':
                d.dropped.append((row.get('scenario', ''), ts))
    return d


def read_integrity(path):
    out = {'has_record': set(), 'rows': defaultdict(list), 'summary': None}
    with open(path, encoding='utf-8') as f:
        for line in f:
            parts = line.strip().split('|')
            if not parts or not parts[0]:
                continue
            kind = parts[0]
            if kind == 'has_record':
                out['has_record'].add(parts[1])
            elif kind == 'summary':
                out['summary'] = dict(p.split('=', 1) for p in parts[1:] if '=' in p)
            else:
                out['rows'][kind].append(parts[1:])
    return out


def rest_stats(samples):
    lat = [s[1] for s in samples]
    errors = sum(1 for s in samples if s[3] != '200')
    return {'count': len(lat), 'p95_ms': percentile(lat, 95), 'p50_ms': percentile(lat, 50),
            'errors': errors, 'error_rate': (errors / len(lat)) if lat else None}


def noise(samples, window, w1_ms):
    """창을 W1 길이 조각으로 나눠 조각마다 p95 — N = 최대 / 최소(K-SC0-3). 끝에 남는 짧은 조각은 버린다."""
    a, b = window
    n_full = int((b - a) // w1_ms)
    chunks = [[] for _ in range(n_full)]
    for sent, lat, _, _ in samples:
        i = int((sent - a) // w1_ms)
        if 0 <= i < n_full:
            chunks[i].append(lat)
    p95s = [percentile(c, 95) for c in chunks if c]
    if len(p95s) < 2:
        return {'chunks': n_full, 'chunk_p95_ms': p95s, 'min_chunk_samples': None, 'N': None}
    return {'chunks': n_full, 'chunk_p95_ms': p95s,
            'min_chunk_samples': min(len(c) for c in chunks),
            'N': max(p95s) / min(p95s)}


def analyze(d, meta, sched, integrity):
    res = {'run_id': meta.get('RUN_ID'), 'csv_rows': d.rows, 'start': meta.get('START'), 'T0': meta.get('T0'),
           'w1_sec': sched['w1_sec'], 'time_scale': sched['scale'], 'warnings': [], 'external': [
               '수집 공백(scrape gap) — Prometheus', 'runiverse.running.room.dropped 증가 — Prometheus',
               'Hikari 시간 초과 · Tomcat 스레드 — Prometheus', 'k6 CPU · chrony offset · AOF/bgsave 겹침 — 호스트']}
    warn = res['warnings']

    # ---- 창별 REST · api_group · 프로브 · WS ----
    phases = {}
    for ph in PHASE_ORDER:
        samples = d.rest.get(ph, [])
        st = rest_stats(samples)
        groups = defaultdict(list)
        for s in samples:
            groups[s[2]].append(s[1])
        st['api_group_p95_ms'] = {g: {'count': len(v), 'p95_ms': percentile(v, 95)} for g, v in sorted(groups.items())}
        st['probe_failed'] = {f'{p}@{h}': n for (p, h, phx), n in sorted(d.probe_failed.items()) if phx == ph}
        st['probe_requests'] = {f'{p}@{h}': n for (p, h, phx), n in sorted(d.probe_count.items()) if phx == ph}
        steady_rtt = d.batch_rtt.get(('steady', ph), [])
        sent = d.batch_sent.get(('steady', ph), 0)
        missed = d.batch_missed.get(('steady', ph), 0)
        st['steady_batch'] = {'rtt_count': len(steady_rtt), 'rtt_p95_ms': percentile(steady_rtt, 95),
                              'rtt_p50_ms': percentile(steady_rtt, 50), 'sent': sent, 'missed': missed,
                              'missed_rate': (missed / sent) if sent else None}
        st['ws_errors'] = {f'{lane}:{code}@{src or "-"}': n
                           for (lane, phx, code, src), n in sorted(d.ws_errors.items()) if phx == ph}
        st['unexpected_close'] = {lane: n for (lane, phx), n in sorted(d.unexpected_close.items()) if phx == ph}
        phases[ph] = st
    res['phases'] = phases

    # ---- 탐침 (pre_spike · overload) ----
    probe = {}
    for ph in ('pre_spike', 'overload'):
        rtt = d.start_rtt.get(('probe', ph), [])
        hs_fail = sum(n for (lane, phx, code), n in d.handshake.items()
                      if lane == 'probe' and phx == ph and code != '101')
        sf = {code: n for (lane, phx, code), n in d.start_failed.items() if lane == 'probe' and phx == ph}
        to = d.start_timeout.get(('probe', ph), 0)
        if to:
            sf['START_TIMEOUT'] = to
        probe[ph] = {'starts': len(rtt), 'start_rtt_median_ms': percentile(rtt, 50),
                     'start_rtt_max_ms': max(rtt) if rtt else None, 'handshake_failures': hs_fail,
                     'start_failures': sf}
    res['probe_lane'] = probe

    # ---- 무효 회차: dropped_iterations · 표본 수 ----
    dropped = defaultdict(lambda: defaultdict(int))
    for scenario, ts in d.dropped:
        dropped[phase_by_time(sched, ts)][scenario] += 1
    res['dropped_iterations'] = {ph: dict(v) for ph, v in dropped.items()}
    invalid = []
    for ph in L60_WINDOWS:
        n = sum(dropped.get(ph, {}).values())
        if n > 0:
            invalid.append(f'{ph} 창 dropped_iterations {n}')
    res['invalid_reasons'] = invalid
    for ph in L60_WINDOWS + REPORT_ONLY_WINDOWS:
        if phases[ph]['count'] < P95_MIN_SAMPLES:
            warn.append(f'{ph} REST 표본 {phases[ph]["count"]} < {P95_MIN_SAMPLES} — p95 근거 부족(규칙 18)')
    for ph in ('pre_spike', 'overload'):
        if phases[ph]['steady_batch']['rtt_count'] < P95_MIN_SAMPLES:
            warn.append(f'{ph} 상시 배치 RTT 표본 {phases[ph]["steady_batch"]["rtt_count"]} < {P95_MIN_SAMPLES}')

    # ---- 잡음 N · k (K-SC0-3) ----
    w1_ms = sched['w1_sec'] * 1000
    nz = {ph: noise(d.rest.get(ph, []), sched['windows'][ph], w1_ms) for ph in ('pre_spike', 'pre_burst')}
    for ph, v in nz.items():
        v['k'] = None if v['N'] is None else max(1.25, v['N'] + 0.10)
        if v['N'] is None:
            warn.append(f'{ph} 잡음 N을 못 냄 — W1 길이 조각이 2개 미만')
        elif v['min_chunk_samples'] < P95_MIN_SAMPLES:
            warn.append(f'{ph} 잡음 조각 최소 표본 {v["min_chunk_samples"]} < {P95_MIN_SAMPLES}')
    res['noise'] = nz

    ps_p95 = phases['pre_spike']['p95_ms']
    pb_p95 = phases['pre_burst']['p95_ms']

    # ---- 회복 관문 ----
    rec_end = sched['windows']['recovery'][1]
    last = [s for s in d.rest.get('recovery', []) if s[0] >= rec_end - 60 * sched['scale'] * 1000]
    last_p95 = percentile([s[1] for s in last], 95)
    gate_limit = None if ps_p95 is None else 1.25 * ps_p95
    res['recovery_gate'] = {'last_min_count': len(last), 'last_min_p95_ms': last_p95, 'limit_ms': gate_limit,
                            'pass': None if last_p95 is None or gate_limit is None else last_p95 <= gate_limit}
    if len(last) < P95_MIN_SAMPLES:
        warn.append(f'회복 관문 표본 {len(last)} < {P95_MIN_SAMPLES}')

    # ---- K-SC9-2 ----
    k = nz['pre_burst']['k']
    w = {ph: {'p95_ms': phases[ph]['p95_ms'], 'ratio': ratio(phases[ph]['p95_ms'], pb_p95),
              'error_rate': phases[ph]['error_rate'], 'errors': phases[ph]['errors'], 'count': phases[ph]['count']}
         for ph in ('w1', 'w2')}
    worse = max((v['ratio'] for v in w.values() if v['ratio'] is not None), default=None)
    # 기준은 메인(REST_HOSTS) readiness만 — 그 밖의 인스턴스(B2 세션)는 보고만 한다
    main_hosts = set(h.strip() for h in (meta.get('REST_HOSTS') or meta.get('APP_HOSTS') or '').split(',') if h.strip())
    readiness_fail = sum(n for (p, h, ph), n in d.probe_failed.items()
                         if p == 'readiness' and ph in ('w1', 'w2') and h in main_hosts)
    other_probe_fail = {f'{p}@{h}': n for (p, h, ph), n in sorted(d.probe_failed.items())
                        if ph in ('w1', 'w2') and h not in main_hosts}
    probed = sorted(set(h for (p, h, ph) in d.probe_count))
    err_ok = all(v['error_rate'] is not None and v['error_rate'] <= 0.001 for v in w.values())
    res['K-SC9-2'] = {
        'pre_burst_p95_ms': pb_p95, 'k': k, 'k_from': 'pre_burst N',
        'k_if_pre_spike_N': nz['pre_spike']['k'], 'windows': w, 'worse_ratio': worse,
        'ratio_ok': None if worse is None or k is None else worse <= k,
        'errors_ok': err_ok, 'main_hosts': sorted(main_hosts), 'readiness_failures_w1_w2': readiness_fail,
        'other_host_probe_failures_w1_w2': other_probe_fail, 'probed_hosts': probed,
        'scrape_gap': 'external',
    }

    # ---- K-SC10-2 ----
    ps_rtt = phases['pre_spike']['steady_batch']['rtt_p95_ms']
    ov = phases['overload']['steady_batch']
    rtt_limit = None if ps_rtt is None else max(1.25 * ps_rtt, ps_rtt + 50)
    probe_fail = probe['overload']['handshake_failures'] + sum(probe['overload']['start_failures'].values())
    steady_ws_err = sum(n for (lane, ph, code, src), n in d.ws_errors.items() if lane == 'steady' and ph == 'overload')
    steady_close = d.unexpected_close.get(('steady', 'overload'), 0)
    ov_rest = phases['overload']['p95_ms']
    res['K-SC10-2'] = {
        'pre_spike_rtt_p95_ms': ps_rtt, 'overload_rtt_p95_ms': ov['rtt_p95_ms'], 'rtt_limit_ms': rtt_limit,
        'rtt_ok': None if ov['rtt_p95_ms'] is None or rtt_limit is None else ov['rtt_p95_ms'] <= rtt_limit,
        'missed_rate': ov['missed_rate'],
        'missed_ok': None if ov['missed_rate'] is None else ov['missed_rate'] <= 0.001,
        'probe_failures': probe_fail, 'steady_ws_errors': steady_ws_err,
        # 닫힘 코드는 태그가 없다 — 예상 밖 닫힘 전체가 4500의 상한이다
        'steady_unexpected_close': steady_close,
        'room_dropped': 'external',
        'validity_overload_rest_ratio': ratio(ov_rest, ps_p95),
        'valid': None if ov_rest is None or ps_p95 is None else ov_rest >= 2 * ps_p95,
    }

    # ---- SC9 유효 조건 ----
    ro_ws = sum(n for (lane, ph, code, src), n in d.ws_errors.items() if ph == 'runners_only')
    l60_err = {ph: phases[ph]['error_rate'] for ph in SC9_VALIDITY_WINDOWS}
    res['SC9_validity'] = {
        'recovery_gate': res['recovery_gate']['pass'], 'runners_only_ws_errors': ro_ws,
        'pre_burst_l60_rest_error_rates': l60_err,
        'l60_errors_ok': all(v is not None and v <= 0.001 for v in l60_err.values()),
    }

    # ---- SC9 끝내기 (K-SC9-4 · K-SC9-5) ----
    def rate(name):
        v = d.finish_rates.get(name, [])
        return {'n': len(v), 'rate': (sum(v) / len(v)) if v else None}

    finisher_err = defaultdict(int)
    for (lane, ph, code, src), n in d.ws_errors.items():
        if lane == 'finisher' and ph in ('w1', 'w2', 'after', 'end'):
            finisher_err[f'{code}@{src or "-"}'] += n
    # 분모는 끝내기 러너 전원 — 못 보낸 러너도 실패 원인으로 들어와야 n이 맞는다
    expected = int(meta.get('FINISH_ROOMS') or 100) * 4
    n60 = len(d.finish_rates.get('v2_finish_within_60s', []))
    if n60 != expected:
        warn.append(f'끝내기 표본 {n60} ≠ 끝내기 러너 {expected} — 결과를 못 남긴 러너가 있다(maxDuration?)')
    first = d.finish_first_sent
    finish = {
        'within_10s': rate('v2_finish_within_10s'), 'run14': rate('v2_finish_run14'),
        'within_60s': rate('v2_finish_within_60s'),
        'ack_p50_ms': percentile(d.finish_ack_ms, 50), 'ack_p95_ms': percentile(d.finish_ack_ms, 95),
        'ack_max_ms': max(d.finish_ack_ms) if d.finish_ack_ms else None,
        'fail_causes': dict(d.finish_fail), 'attempts': d.finish_attempts,
        'errors_received_after_T0': dict(finisher_err), 'early_finish': d.early_finish,
        'acked_users': len(d.finish_acked_users), 'finishers_expected': expected,
        'first_sent_vs_T0_ms': {'n': len(first), 'min': min(first) if first else None,
                                'max': max(first) if first else None},
    }
    i1 = None
    if integrity is not None:
        missing = sorted(d.finish_acked_users - integrity['has_record'])
        i1 = {'ack_without_record': len(missing), 'users': missing[:50],
              'record_without_ack': len(integrity['has_record'] - d.finish_acked_users)}
    finish['I1'] = i1
    res['SC9_finish'] = finish
    ten = finish['within_10s']['rate']
    res['K-SC9-5'] = {
        'within_10s_rate': ten, 'within_10s_ok': None if ten is None else ten >= 0.99,
        'internal_server_error_to_finish': finisher_err.get('INTERNAL_SERVER_ERROR@RUNNING_FINISH', 0),
        'ack_without_record': None if i1 is None else i1['ack_without_record'],
        'scrape_gap': 'external',
    }
    if integrity is not None:
        res['integrity'] = {'summary': integrity['summary'],
                            'rows': {k: len(v) for k, v in integrity['rows'].items() if k != 'info'},
                            'info': integrity['rows'].get('info', [])}
    return res


def fmt(v, unit='', digits=0):
    if v is None:
        return '-'
    if isinstance(v, bool):
        return '통과' if v else '실패'
    if isinstance(v, float):
        return f'{v:.{digits}f}{unit}'
    return f'{v}{unit}'


def pct(v):
    return '-' if v is None else f'{v * 100:.2f}%'


def report(res):
    out = []
    p = out.append
    p(f'# 합친 회차 분석 — run_id={res["run_id"]}')
    p(f'start {res["start"]} · T0 {res["T0"]} · W1 {res["w1_sec"]:.1f}초 · TIME_SCALE {res["time_scale"]} · CSV {res["csv_rows"]}줄')
    p('')
    p('## 창별 (인증 REST = rest_mix + rest_status)')
    p(f'{"창":<13}{"REST 수":>8}{"p95":>9}{"오류":>9}{"배치 p95":>10}{"배치 수":>8}{"빠짐":>8}{"WS 오류":>8}{"끊김":>6}')
    for ph, st in res['phases'].items():
        sb = st['steady_batch']
        p(f'{ph:<13}{st["count"]:>8}{fmt(st["p95_ms"], "", 1):>9}{pct(st["error_rate"]):>9}'
          f'{fmt(sb["rtt_p95_ms"], "", 1):>10}{sb["rtt_count"]:>8}{pct(sb["missed_rate"]):>8}'
          f'{sum(st["ws_errors"].values()):>8}{sum(st["unexpected_close"].values()):>6}')
    p('')
    p('## api_group p95 (보고만)')
    for ph in ('pre_spike', 'overload', 'pre_burst', 'w1', 'w2'):
        g = res['phases'][ph]['api_group_p95_ms']
        p(f'{ph}: ' + ', '.join(f'{k} {fmt(v["p95_ms"], "", 0)}({v["count"]})' for k, v in g.items()))
    p('')
    p('## 프로브 실패 (창별)')
    any_fail = False
    for ph, st in res['phases'].items():
        if st['probe_failed']:
            any_fail = True
            p(f'{ph}: {st["probe_failed"]}')
    if not any_fail:
        p('없음')
    p('')
    p('## 탐침 시작')
    for ph, v in res['probe_lane'].items():
        p(f'{ph}: 시작 {v["starts"]}회 · RTT 중앙 {fmt(v["start_rtt_median_ms"], "ms", 0)} · 최대 {fmt(v["start_rtt_max_ms"], "ms", 0)}'
          f' · 핸드셰이크 실패 {v["handshake_failures"]} · 시작 실패 {v["start_failures"] or 0}')
    p('')
    p('## 잡음 N (K-SC0-3)')
    for ph, v in res['noise'].items():
        p(f'{ph}: 조각 {v["chunks"]}개 · N {fmt(v["N"], "", 2)} · k {fmt(v["k"], "", 2)} · 조각 최소 표본 {fmt(v["min_chunk_samples"])}')
    g = res['recovery_gate']
    p('')
    p(f'## 회복 관문 — 마지막 1분 p95 {fmt(g["last_min_p95_ms"], "ms", 1)} ≤ {fmt(g["limit_ms"], "ms", 1)} '
      f'(표본 {g["last_min_count"]}) → {fmt(g["pass"])}')
    s9 = res['K-SC9-2']
    p('')
    p(f'## K-SC9-2 입력 — 몰림 전 p95 {fmt(s9["pre_burst_p95_ms"], "ms", 1)}, k {fmt(s9["k"], "", 2)} (급증 전 N이면 {fmt(s9["k_if_pre_spike_N"], "", 2)})')
    for ph, v in s9['windows'].items():
        p(f'{ph}: p95 {fmt(v["p95_ms"], "ms", 1)} · 비율 {fmt(v["ratio"], "배", 2)} · 오류 {pct(v["error_rate"])} ({v["errors"]}/{v["count"]})')
    p(f'나쁜 쪽 비율 {fmt(s9["worse_ratio"], "배", 2)} ≤ k → {fmt(s9["ratio_ok"])} · 오류 ≤ 0.1% → {fmt(s9["errors_ok"])}'
      f' · 메인 readiness 실패 {s9["readiness_failures_w1_w2"]} · 수집 공백 외부')
    p(f'프로브 대상 {", ".join(s9["probed_hosts"]) or "-"} · 메인 {", ".join(s9["main_hosts"]) or "-"}'
      f' · 메인 밖 프로브 실패(보고만) {s9["other_host_probe_failures_w1_w2"] or 0}')
    s10 = res['K-SC10-2']
    p('')
    p(f'## K-SC10-2 입력 — 상시 배치 p95 {fmt(s10["overload_rtt_p95_ms"], "ms", 1)} ≤ {fmt(s10["rtt_limit_ms"], "ms", 1)}'
      f' (급증 전 {fmt(s10["pre_spike_rtt_p95_ms"], "ms", 1)}) → {fmt(s10["rtt_ok"])}')
    p(f'빠짐 {pct(s10["missed_rate"])} → {fmt(s10["missed_ok"])} · 탐침 실패 {s10["probe_failures"]} · 상시 WS 오류 {s10["steady_ws_errors"]}'
      f' · 상시 예상 밖 닫힘 {s10["steady_unexpected_close"]}(4500 상한) · room.dropped 외부')
    p(f'유효 조건: 과부하 REST p95 / 급증 전 = {fmt(s10["validity_overload_rest_ratio"], "배", 2)} ≥ 2 → {fmt(s10["valid"])}')
    v = res['SC9_validity']
    p('')
    p(f'## SC9 유효 조건 — 회복 관문 {fmt(v["recovery_gate"])} · 러너만 WS 오류 {v["runners_only_ws_errors"]}'
      f' · 몰림 전까지 L60 창 REST 오류 ≤ 0.1% {fmt(v["l60_errors_ok"])}')
    f = res['SC9_finish']
    p('')
    fs = f['first_sent_vs_T0_ms']
    p(f'## SC9 끝내기 — ack {f["acked_users"]}명 · 전송 {f["attempts"]}회 · 이른 끝남 {f["early_finish"]}'
      f' · 첫 전송 T0+{fmt(fs["min"], "", 0)}–{fmt(fs["max"], "", 0)} ms ({fs["n"]}명)')
    p(f'10초 {pct(f["within_10s"]["rate"])} · run14 {pct(f["run14"]["rate"])} · 60초 {pct(f["within_60s"]["rate"])}'
      f' (n={f["within_60s"]["n"]} / 끝내기 러너 {f["finishers_expected"]})')
    p(f'ack p50 {fmt(f["ack_p50_ms"], "ms", 0)} · p95 {fmt(f["ack_p95_ms"], "ms", 0)} · 최대 {fmt(f["ack_max_ms"], "ms", 0)}'
      f' · 실패 원인 {f["fail_causes"] or 0} · T0 뒤 받은 ERROR {f["errors_received_after_T0"] or 0}')
    i1 = f['I1']
    p('I1 ack_without_record: ' + ('무결성 출력 없음' if i1 is None
                                    else f'{i1["ack_without_record"]} (ack 없는 기록 {i1["record_without_ack"]})'))
    s5 = res['K-SC9-5']
    p(f'K-SC9-5 입력 — 10초 ≥ 99% {fmt(s5["within_10s_ok"])} · 끝내기가 받은 INTERNAL_SERVER_ERROR {s5["internal_server_error_to_finish"]}'
      f' · ack_without_record {fmt(s5["ack_without_record"])} · 수집 공백 외부')
    if 'integrity' in res:
        p(f'무결성: {res["integrity"]["summary"]}')
    p('')
    p('## 무효 · 경고')
    p('dropped_iterations: ' + (json.dumps(res['dropped_iterations'], ensure_ascii=False) if res['dropped_iterations'] else '0'))
    p('무효 사유: ' + ('; '.join(res['invalid_reasons']) if res['invalid_reasons'] else '없음'))
    for w in res['warnings']:
        p(f'경고: {w}')
    p('외부에서 볼 것: ' + ' · '.join(res['external']))
    return '\n'.join(out) + '\n'


def main():
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument('--csv', required=True)
    ap.add_argument('--meta', required=True)
    ap.add_argument('--integrity')
    ap.add_argument('--out')
    args = ap.parse_args()

    meta = read_meta(args.meta)
    if 'START' not in meta:
        sys.exit('meta에 START가 없습니다 — [회차] 줄을 못 찾은 회차다')
    sched = schedule(meta)
    if 'T0' in meta and abs(parse_iso_ms(meta['T0']) - sched['t0_ms']) > 5:
        sys.exit(f'meta T0({meta["T0"]})와 일정으로 계산한 T0가 다르다 — TIME_SCALE · RECOVERY_EXTRA_MIN · L60을 확인')
    integrity = read_integrity(args.integrity) if args.integrity else None
    res = analyze(load_csv(args.csv), meta, sched, integrity)

    out_dir = args.out or os.path.dirname(os.path.abspath(args.csv))
    os.makedirs(out_dir, exist_ok=True)
    text = report(res)
    with open(os.path.join(out_dir, 'report.txt'), 'w', encoding='utf-8') as f:
        f.write(text)
    with open(os.path.join(out_dir, 'analysis.json'), 'w', encoding='utf-8') as f:
        json.dump(res, f, ensure_ascii=False, indent=2)
    sys.stdout.write(text)


if __name__ == '__main__':
    main()
