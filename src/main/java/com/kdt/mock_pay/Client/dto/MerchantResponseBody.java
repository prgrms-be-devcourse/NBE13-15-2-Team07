package com.kdt.mock_pay.Client.dto;

public record MerchantResponseBody(
        String result,   // 2xx : RECORDED, DUPLICATE, IGNORED_..., CANCELED, NOT_RECORDED
        String code      // 4xx·5xx : VALIDATION_ERROR, INVALID_API_KEY, CHALLENGE_ENDED ...
) {
}
