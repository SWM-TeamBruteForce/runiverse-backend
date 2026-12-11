package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RoomPlayer;

// 참가자의 프로필 사본(닉네임 · 사진 key)만 저장한다
public interface UpdatePlayerProfilePort {

    void updateProfile(RoomPlayer player);
}
