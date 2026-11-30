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

// ⚠ 테스트 전용. stub 프로필로 실행할 때만 등록됨
// 가맹점명으로 우리 서버의 X1·X2 응답을 흉내 냄 (서버를 재시작하면 기억이 초기화됨)
@Slf4j
@Profile("stub")
@RestController
@RequestMapping("/api/external/payments")
public class StubMerchantController {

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

        if (!apiKey.equals(key)) {
            return ResponseEntity.status(401).body(Map.of("code", "INVALID_API_KEY"));
        }

        String txId = String.valueOf(body.get("transactionId"));
        String merchantName = String.valueOf(body.get("merchantName"));
        merchantByTx.put(txId, merchantName);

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

        String merchantName = merchantByTx.getOrDefault(transactionId, "");
        if (merchantName.equals("STUB_CANCEL_ENDED")) {
            return ResponseEntity.status(409).body(Map.of("code", "CHALLENGE_ENDED"));
        }
        if (merchantName.equals("STUB_CANCEL_ERROR")) {
            return ResponseEntity.internalServerError().body(Map.of("code", "INTERNAL_SERVER_ERROR"));
        }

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
