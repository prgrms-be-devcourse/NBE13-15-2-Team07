package com.kdt.mock_pay.Payment.Entity;

/** 우리 서버 호출 결과. 2xx 응답이면 SUCCESS, 그 외(4xx·5xx·타임아웃·연결 실패)는 FAILED. */
public enum DeliveryStatus {
    SUCCESS, FAILED
}
