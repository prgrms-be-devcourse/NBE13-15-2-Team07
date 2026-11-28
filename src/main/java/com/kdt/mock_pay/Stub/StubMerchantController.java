package com.kdt.mock_pay.Stub;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

// ⚠ 테스트 전용. stub 프로필로 실행할 때만 등록됨
// 가맹점명으로 우리 서버의 응답을 흉내 냄
@Profile("stub")
@RestController
@RequestMapping("/api/external/payments")
public class StubMerchantController {

    @Value("${mock-pay.merchant.api-key}")
    private String apiKey;

    // 가짜 X1
    @PostMapping
    public ResponseEntity<Map<String, Object>> receive(
            @RequestHeader(value = "X-API-KEY", required = false) String key,
            @RequestBody Map<String, Object> body) throws InterruptedException {

        if (!apiKey.equals(key)) {
            return ResponseEntity.status(401).body(Map.of("code", "INVALID_API_KEY"));
        }

        String merchantName = String.valueOf(body.get("merchantName"));
        switch (merchantName) {
            case "STUB_TIMEOUT" -> {
                Thread.sleep(6_000);   // 응답 타임아웃(5초)보다 길게
                return ResponseEntity.ok(Map.of("result", "RECORDED"));
            }
            case "STUB_REJECT" -> {
                return ResponseEntity.badRequest().body(Map.of("code", "VALIDATION_ERROR"));
            }
            case "STUB_ERROR" -> {
                return ResponseEntity.internalServerError().body(Map.of("code", "INTERNAL_SERVER_ERROR"));
            }
            default -> {
                return ResponseEntity.ok(Map.of(
                        "transactionId", body.get("transactionId"),
                        "result", "RECORDED",
                        "expenseId", 1,
                        "category", "FOOD",
                        "excluded", false));
            }
        }
    }
}
