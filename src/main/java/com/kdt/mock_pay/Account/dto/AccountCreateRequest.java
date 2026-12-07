package com.kdt.mock_pay.Account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * M1 통장 개설 요청 본문. 컨트롤러의 {@code @Valid}가 아래 규칙을 검사한다.
 * 규칙을 어기면 400 VALIDATION_ERROR (fieldErrors에 필드별 문구가 담김).
 *
 * @param ownerName 예금주 이름 (필수, 30자 이하)
 * @param bankname  은행 이름 (선택, 비우면 서비스에서 "모의은행"으로 채움)
 */
public record AccountCreateRequest(

        @NotBlank(message = "예금주 이름을 입력해 주세요")
        @Size(max = 30, message = "예금주 이름은 30자 이하로 입력")
        String ownerName,

        @Size(max = 30, message = "은행 이름은 30자 이하로 입력")
        String bankname
) {
}
