package com.kdt.mock_pay.Payment.Entity;

/**
 * 결제 상태. 모든 결제는 PENDING에서 시작해 아래처럼 한 방향으로만 바뀐다.
 * <pre>
 *  PENDING ─approve(X1 성공)───▶ APPROVED ─cancel(X2 성공)─▶ CANCELED
 *     ├────reject(직접 거절/잔액 부족)▶ REJECTED
 *     └────fail(X1 실패)────────────▶ FAILED
 * </pre>
 * 허용되지 않은 전이는 Payment 엔티티가 409(INVALID_PAYMENT_STATUS)로 막는다.
 */
public enum PaymentStatus {
    PENDING,   // 결제 생성됨, 승인 대기
    APPROVED,  // 승인 완료 (잔액 차감됨)
    REJECTED,  // 거절됨 (직접 거절 또는 잔액 부족)
    FAILED,    // 우리 서버(X1) 전달 실패
    CANCELED   // 승인 취소됨 (환불 완료)
}
