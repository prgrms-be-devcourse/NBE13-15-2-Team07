package com.kdt.mock_pay.Account.Controller;

import com.kdt.mock_pay.Account.Service.AccountService;
import com.kdt.mock_pay.Account.dto.AccountCreateRequest;
import com.kdt.mock_pay.Account.dto.AccountResponse;
import com.kdt.mock_pay.Account.dto.DepositRequest;
import com.kdt.mock_pay.Account.dto.DepositResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/mock-pay/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse open(@Valid @RequestBody AccountCreateRequest request){
        return accountService.open(request);
    }

    // M8 : 통장 조회 → 200 (AccountResponse), 없는 번호면 404
    @GetMapping("/{fintechUseNum}")
    public AccountResponse get(
            @PathVariable
            @Pattern(regexp = "\\d{24}", message = "핀테크이용번호는 숫자 24자리입니다.")
            String fintechUseNum){
        return accountService.find(fintechUseNum);
    }

    @PostMapping("/{fintechUseNum}/deposits")
    @ResponseStatus(HttpStatus.CREATED)
    public DepositResponse deposit(
            @PathVariable
            @Pattern(regexp = "\\d{24}", message = "핀테크이용번호는 숫자 24자리입니다.")
            String fintechUseNum,
            @Valid @RequestBody DepositRequest request){

        return accountService.deposit(fintechUseNum, request);
    }

}
