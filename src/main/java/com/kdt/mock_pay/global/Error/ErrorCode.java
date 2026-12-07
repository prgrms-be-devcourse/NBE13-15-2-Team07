package com.kdt.mock_pay.global.Error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

/**
 * API가 돌려줄 수 있는 오류 목록. 각 항목은 "HTTP 상태 + 사용자 문구"를 한 쌍으로 가진다.
 *
 * <p>쓰는 곳:
 * <ul>
 *   <li>{@link BusinessException} : 서비스 계층에서 어떤 오류인지 알려 줄 때</li>
 *   <li>{@link GlobalExceptionHandler} : 예외를 HTTP 응답으로 바꿀 때 상태 코드를 꺼내 씀</li>
 *   <li>{@link ErrorResponse} : 응답 JSON의 {@code code}(항목 이름)·{@code message}(문구)</li>
 * </ul>
 *
 * <p>"[명세 외]"는 API 명세에는 없지만 서버가 안전하게 응답하려고 추가한 항목이다.
 */
@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    //400 : 입력값 형식 범위 오류, JSON 문법 오류, 파라미터 타입 오류
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),

    //404
    NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다."), //[명세 외] 없는 URL
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다."), //없는 핀테크이용번호
    PAYMENT_NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다."), //없는 거래 ID

    //405 : [명세 외] 경로는 있는데 지원하지 않는 HTTP 메서드
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식입니다."),

    //409 : 거절된 결제 승인, 대기 중인 결제 취소처럼 상태가 맞지 않음
    INVALID_PAYMENT_STATUS(HttpStatus.CONFLICT, "지금 결제 상태에서는 처리할 수 없습니다."),

    //500 : [명세 외] 처리하지 못한 예외
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다."),

    //502 : M5에서 우리 서버로 취소(X2) 전달 실패 -> 결제는 승인 상태 유지
    CANCEL_NOT_DELIVERED(HttpStatus.BAD_GATEWAY, "가맹점에 취소를 전달하지 못해 승인 상태를 유지합니다.");

    /** 응답에 쓸 HTTP 상태 코드 */
    private final HttpStatus status;
    /** 응답에 담을 사용자용 문구 */
    private final String message;
}
