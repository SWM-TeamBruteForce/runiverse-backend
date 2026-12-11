-- KEYS[1] 쿨다운 키, ARGV[1] 값, ARGV[2] 새로 걸 남은 길이(ms).
-- 남은 시간이 새 길이보다 짧을 때만(키 없음 -2 포함) 새로 건다 — 이미 걸린 더 긴 쿨다운을 줄이지 않고, 같은 결과를 다시 받아도 늘지 않는다.
-- 만료 없는 키(-1)는 줄이지 않으려고 그대로 둔다
local remaining = redis.call('PTTL', KEYS[1])
if remaining == -1 or remaining >= tonumber(ARGV[2]) then
    return 0
end
redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
return 1
