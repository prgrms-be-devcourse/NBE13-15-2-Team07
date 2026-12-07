package com.kdt.mock_pay.Payment.Entity;

/** 호출을 일으킨 주체. */
public enum DeliveryTrigger {
    USER,        // 사용자의 승인(M3)·취소(M5) 요청
    NET_CANCEL   // X1 타임아웃 뒤 서버가 자동으로 보낸 망취소 X2
}
