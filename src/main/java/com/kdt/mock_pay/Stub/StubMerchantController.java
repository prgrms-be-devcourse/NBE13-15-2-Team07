package com.kdt.mock_pay.Stub;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 가짜 "우리 서버(가맹점)". 실제 우리 서버 없이도 X1·X2 연동을 시험해 보기 위한 테스트 전용 컨트롤러.
 *
 * <p>사용 방법: {@code stub} 프로필로 실행하고, mock-pay.merchant.base-url을 이 서버 자신으로 지정한다.
 * 그러면 MerchantClient가 보낸 요청을 이 컨트롤러가 받아서 가맹점 이름에 따라 정해진 응답을 돌려준다.
 *
 * <pre>
 *  결제 생성 시 merchantName   X1(승인 전송) 결과           X2(취소 전송) 결과
 *  STUB_TIMEOUT                6초 지연 후 기록 → 타임아웃   일반 규칙 (망취소 시험용: 기록은 6초 뒤에야 생김)
 *  STUB_REJECT                 400 VALIDATION_ERROR         -
 *  STUB_ERROR                  500                          -
 *  STUB_CANCEL_ENDED           정상 기록(200)               409 CHALLENGE_ENDED
 *  STUB_CANCEL_ERROR           정상 기록(200)               500
 *  그 외                       정상 기록(200)               기록 있음 CANCELED / 이미 취소 DUPLICATE / 없음 NOT_RECORDED
 * </pre>
 */
// ⚠ 테스트 전용. stub 프로필로 실행할 때만 등록됨
// 가맹점명으로 우리 서버의 X1·X2 응답을 흉내 냄 (서버를 재시작하면 기억이 초기화됨)
@Slf4j
@Profile("stub")
@RestController
@RequestMapping("/api/external/payments")
public class StubMerchantController {

    /** MerchantProperties와 같은 설정값. 요청의 X-API-KEY 헤더와 비교해 인증을 흉내 낸다. */
    @Value("${mock-pay.merchant.api-key}")
    private String apiKey;

    private final Set<String> recorded = ConcurrentHashMap.newKeySet();       // 기록된 거래
    private final Set<String> canceled = ConcurrentHashMap.newKeySet();       // 취소된 거래
    private final Map<String, String> merchantByTx = new ConcurrentHashMap<>(); // 거래 → 가맹점명

    // 가짜 X1
    @PostMapping
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = "X-API-KEY", required = false) String key,
            @RequestBody Map<String, Object> body) throws InterruptedException {

        // API 키가 다르면 401 (실제 우리 서버의 인증 실패 응답을 흉내)
        if (!apiKey.equals(key)) {
            return ResponseEntity.status(401).body(Map.of("code", "INVALID_API_KEY"));
        }

        String txId = String.valueOf(body.get("transactionId"));
        String merchantName = String.valueOf(body.get("merchantName"));
        merchantByTx.put(txId, merchantName);   // X2에서 같은 시나리오를 이어 가려고 거래별로 기억

        switch (merchantName) {
            case "STUB_TIMEOUT" -> {
                Thread.sleep(6_000);       // 모의 결제 서버는 5초에 포기하지만
                recorded.add(txId);        // 우리 서버는 6초 뒤에 결국 기록함
                log.info("[STUB X1] recorded after timeout. txId={}", txId);
                return ResponseEntity.ok(Map.of("transactionId", txId, "result", "RECORDED"));
            }
            case "STUB_REJECT" -> {
                return ResponseEntity.badRequest().body(Map.of("code", "VALIDATION_ERROR"));
            }
            case "STUB_ERROR" -> {
                return ResponseEntity.internalServerError().body(Map.of("code", "INTERNAL_SERVER_ERROR"));
            }
            default -> {
                // STUB_CANCEL_ENDED, STUB_CANCEL_ERROR도 X1은 정상 기록
                recorded.add(txId);
                return ResponseEntity.ok(Map.of(
                        "transactionId", txId, "result", "RECORDED",
                        "expenseId", 1, "category", "FOOD", "excluded", false));
            }
        }
    }

    // 가짜 X2
    @PostMapping("/{transactionId}/cancel")
    public ResponseEntity<Map<String, Object>> cancel(
            @RequestHeader(value = "X-API-KEY", required = false) String key,
            @PathVariable String transactionId) {

        if (!apiKey.equals(key)) {
            return ResponseEntity.status(401).body(Map.of("code", "INVALID_API_KEY"));
        }

        // X1 때 기억해 둔 가맹점명으로 취소 실패 시나리오를 재현
        String merchantName = merchantByTx.getOrDefault(transactionId, "");
        if (merchantName.equals("STUB_CANCEL_ENDED")) {
            return ResponseEntity.status(409).body(Map.of("code", "CHALLENGE_ENDED"));
        }
        if (merchantName.equals("STUB_CANCEL_ERROR")) {
            return ResponseEntity.internalServerError().body(Map.of("code", "INTERNAL_SERVER_ERROR"));
        }

        // 기록이 있으면 삭제하고 CANCELED, 이미 취소했으면 DUPLICATE(중복 취소도 성공 취급), 기록이 없으면 NOT_RECORDED
        if (recorded.remove(transactionId)) {
            canceled.add(transactionId);
            return ResponseEntity.ok(Map.of("transactionId", transactionId, "result", "CANCELED"));
        }
        if (canceled.contains(transactionId)) {
            return ResponseEntity.ok(Map.of("transactionId", transactionId, "result", "DUPLICATE"));
        }
        return ResponseEntity.ok(Map.of("transactionId", transactionId, "result", "NOT_RECORDED"));
    }
}
