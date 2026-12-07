package com.kdt.mock_pay.Client.dto;

/**
 * 우리 서버 응답 본문(JSON)을 읽어 담는 객체. MerchantClient.readBody()가 변환한다.
 * 성공이면 result, 실패면 code 필드가 채워지고 나머지 필드는 무시한다.
 * 이 값은 MerchantResponse.result에 합쳐져 호출 기록(Delivery)에 남는다.
 */
public record MerchantResponseBody(
        String result,   // 2xx : RECORDED, DUPLICATE, IGNORED_..., CANCELED, NOT_RECORDED
        String code      // 4xx·5xx : VALIDATION_ERROR, INVALID_API_KEY, CHALLENGE_ENDED ...
) {
}
