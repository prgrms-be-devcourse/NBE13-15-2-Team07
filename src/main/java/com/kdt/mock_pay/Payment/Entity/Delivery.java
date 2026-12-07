package com.kdt.mock_pay.Payment.Entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 우리 서버 호출 기록 엔티티 (테이블 {@code mock_delivery}).
 *
 * <p>X1(승인 전송)·X2(취소 전송)를 보낼 때마다 "언제, 무엇을, 누가 시켜서, 어떤 결과였는지"를 한 줄씩 남긴다.
 * 결제 상태만으로는 알 수 없는 연동 이력(타임아웃, 망취소 여부 등)을 추적하고
 * 문제가 생겼을 때 수동 확인하기 위한 용도다.
 *
 * <p>만드는 곳: PaymentService (성공은 {@link #success}, 실패는 {@link #failure})
 */
@Entity
@Table(name = "mock_delivery")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Delivery {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_id", nullable = false)
    private Payment payment;

    /** 호출 종류 : APPROVE(X1) / CANCEL(X2) */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private DeliveryEventType eventType;

    /** 호출 주체 : USER(사용자 요청) / NET_CANCEL(자동 망취소) */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private DeliveryTrigger triggerType;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(nullable = false, length = 20)
    private DeliveryStatus status;

    private Integer httpCode;     // 타임아웃·연결 실패면 null

    @Column(length = 50)
    private String result;        // 우리 서버 응답의 result 또는 code

    /** 실패 사유 (성공이면 null) */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(length = 30)
    private FailureReason errorType;

    /** 요청을 보낸 시각 */
    @Column(nullable = false)
    private LocalDateTime requestedAt;

    /** 응답을 받은 시각 (응답을 못 받았으면 null) */
    private LocalDateTime respondedAt;

    private Delivery(Payment payment, DeliveryEventType eventType, DeliveryTrigger triggerType,
                     DeliveryStatus status, Integer httpCode, String result, FailureReason errorType,
                     LocalDateTime requestedAt, LocalDateTime respondedAt) {
        this.payment = payment;
        this.eventType = eventType;
        this.triggerType = triggerType;
        this.status = status;
        this.httpCode = httpCode;
        this.result = result;
        this.errorType = errorType;
        this.requestedAt = requestedAt;
        this.respondedAt = respondedAt;
    }

    // 2xx 응답
    public static Delivery success(Payment payment, DeliveryEventType eventType, DeliveryTrigger triggerType,
                                   int httpCode, String result,
                                   LocalDateTime requestedAt, LocalDateTime respondedAt) {
        return new Delivery(payment, eventType, triggerType, DeliveryStatus.SUCCESS,
                httpCode, result, null, requestedAt, respondedAt);
    }

    // 4xx·5xx 응답(httpCode 있음) 또는 타임아웃(httpCode·respondedAt 없음)
    public static Delivery failure(Payment payment, DeliveryEventType eventType, DeliveryTrigger triggerType,
                                   FailureReason errorType, Integer httpCode, String result,
                                   LocalDateTime requestedAt, LocalDateTime respondedAt) {
        return new Delivery(payment, eventType, triggerType, DeliveryStatus.FAILED,
                httpCode, result, errorType, requestedAt, respondedAt);
    }
}
