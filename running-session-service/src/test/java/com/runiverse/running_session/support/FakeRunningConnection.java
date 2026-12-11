package com.runiverse.running_session.support;

import com.runiverse.running_session.application.running.port.out.RunningComboPeer;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

// 연결표 · 갈아타기 · 탈퇴 닫기 테스트용 연결 — 닫힌 횟수와 받은 진행 · 콤보를 남긴다
public final class FakeRunningConnection implements RunningConnection {

    private final String id;
    private final Instant registeredAt;
    private final List<RunningProgress> progresses = new ArrayList<>();
    private final List<List<RunningComboPeer>> combos = new ArrayList<>();
    private final List<RunningReadyNotice> readies = new ArrayList<>();
    private final List<GetRunningWaitingResult> members = new ArrayList<>();
    private int supersededCloses;
    private int accountDeletionCloses;

    public FakeRunningConnection(String id, Instant registeredAt) {
        this.id = id;
        this.registeredAt = registeredAt;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public Instant registeredAt() {
        return registeredAt;
    }

    @Override
    public void closeSuperseded() {
        supersededCloses++;
    }

    @Override
    public void closeForAccountDeletion() {
        accountDeletionCloses++;
    }

    @Override
    public void sendProgress(RunningProgress progress) {
        progresses.add(progress);
    }

    @Override
    public void sendCombo(List<RunningComboPeer> peers) {
        combos.add(peers);
    }

    @Override
    public void sendReady(RunningReadyNotice notice) {
        readies.add(notice);
    }

    @Override
    public void sendMembers(GetRunningWaitingResult waiting) {
        members.add(waiting);
    }

    public List<GetRunningWaitingResult> members() {
        return members;
    }

    public List<RunningReadyNotice> readies() {
        return readies;
    }

    public List<List<RunningComboPeer>> combos() {
        return combos;
    }

    public List<RunningProgress> progresses() {
        return progresses;
    }

    public int supersededCloses() {
        return supersededCloses;
    }

    public int accountDeletionCloses() {
        return accountDeletionCloses;
    }
}
