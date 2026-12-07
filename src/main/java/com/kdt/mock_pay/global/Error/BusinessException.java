package com.kdt.mock_pay.global.Error;

import lombok.Getter;

/**
 * 서비스 규칙을 어겼을 때 던지는 예외 (예: 없는 통장, 상태가 맞지 않는 결제).
 *
 * <p>흐름: Service/Entity에서 {@code throw new BusinessException(ErrorCode.XXX)}
 * → {@link GlobalExceptionHandler#handleBusiness}가 받아서
 * → {@link ErrorCode}에 적힌 HTTP 상태와 문구로 {@link ErrorResponse} JSON을 만들어 응답한다.
 */
//RuntimeException -> throws 선언이 필요 없습니다. 메서드마다 예외를 선언하지 않아도 됨
@Getter
public class BusinessException extends RuntimeException {
    /** 어떤 오류인지 (HTTP 상태·문구를 함께 들고 있음). 예외 핸들러가 이 값을 꺼내 응답을 만든다. */
    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage()); //로그 오류 문구가 보이도록 부모에게 전달
        this.errorCode = errorCode;
    }
}
