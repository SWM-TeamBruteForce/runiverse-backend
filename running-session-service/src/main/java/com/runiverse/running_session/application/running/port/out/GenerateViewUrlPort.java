package com.runiverse.running_session.application.running.port.out;

// 사진 key로 앱이 바로 받을 수 있는 보기 주소를 만든다(D-97)
public interface GenerateViewUrlPort {

    String generate(String key);
}
