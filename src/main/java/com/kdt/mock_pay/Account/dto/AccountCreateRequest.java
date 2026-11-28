package com.kdt.mock_pay.Account.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AccountCreateRequest(

        @NotBlank(message = "예금주 이름을 입력해 주세요")
        @Size(max = 30, message = "예금주 이름은 30자 이하로 입력")
        String ownerName,

        @Size(max = 30, message = "은행 이름은 30자 이하로 입력")
        String bankname
) {
}
