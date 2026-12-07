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

/**
 * 통장 API의 입구 (기본 경로 {@code /mock-pay/accounts}).
 *
 * <p>컨트롤러의 역할은 "요청 받기 → 입력값 검증 → 서비스 호출 → 결과 반환"까지다.
 * 실제 업무 로직은 {@link AccountService}가 하고, 검증 실패 시 발생하는 예외는
 * GlobalExceptionHandler가 400 응답으로 바꿔 준다.
 *
 * <pre>
 *  POST /mock-pay/accounts                          M1 통장 개설      → 201
 *  GET  /mock-pay/accounts/{fintechUseNum}          M8 통장 조회      → 200 / 404
 *  POST /mock-pay/accounts/{fintechUseNum}/deposits 입금              → 201
 * </pre>
 */
@RestController
@RequestMapping("/mock-pay/accounts")
@RequiredArgsConstructor
public class AccountController {

    private final AccountService accountService;

    /** M1 : 통장 개설. 본문은 {@code @Valid}로 검증하고 성공하면 201 Created. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountResponse open(@Valid @RequestBody AccountCreateRequest request){
        return accountService.open(request);
    }

    // M8 : 통장 조회 → 200 (AccountResponse), 없는 번호면 404
    // 핀테크이용번호는 숫자 24자리만 허용 (형식이 틀리면 서비스까지 가지 않고 400)
    @GetMapping("/{fintechUseNum}")
    public AccountResponse get(
            @PathVariable
            @Pattern(regexp = "\\d{24}", message = "핀테크이용번호는 숫자 24자리입니다.")
            String fintechUseNum){
        return accountService.find(fintechUseNum);
    }

    /** 입금 : 잔액을 늘리고 원장에 기록한 뒤 201 Created. 입금 한도는 DepositRequest에서 검증. */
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
