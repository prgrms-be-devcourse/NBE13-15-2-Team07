package com.kdt.nbe13152team07.payment.dto;

public record PaymentReceiptResponse(
        String transactionId,
        ReceiptResult result,
        Long expenseId,
        String category,
        Boolean excluded
) {
    public static PaymentReceiptResponse recorded(String transactionId, Long expenseId,
                                                  String category, boolean excluded) {
        return new PaymentReceiptResponse(
                transactionId, ReceiptResult.RECORDED, expenseId, category, excluded
        );
    }

    // X2 취소 완료
    public static PaymentReceiptResponse canceled(String transactionId) {
        return new PaymentReceiptResponse(
                transactionId, ReceiptResult.CANCELED, null, null, null
        );
    }

    // 기록하지 않고 끝난 결과 (IGNORED_*, NOT_RECORDED, DUPLICATE): 지출 정보 없이 result만
    public static PaymentReceiptResponse ignored(String transactionId, ReceiptResult result) {
        return new PaymentReceiptResponse(
                transactionId, result, null, null, null
        );
    }

    // 같은 transactionId가 다시 들어왔을 때: 첫 응답 내용 그대로, result만 DUPLICATE
    public PaymentReceiptResponse asDuplicate() {
        return new PaymentReceiptResponse(
                transactionId, ReceiptResult.DUPLICATE, expenseId, category, excluded
        );
    }

}
