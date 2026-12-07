package com.kdt.mock_pay.global.Util;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * 목록 API 공통 페이지 응답.
 *
 * <p>스프링 데이터의 {@link Page}는 응답 JSON으로 그대로 내보내기엔 필드가 많고 모양이 바뀔 수 있어서,
 * 클라이언트가 필요로 하는 값(내용·페이지 번호·크기·전체 개수·전체 페이지 수)만 뽑아 고정된 모양으로 만든다.
 *
 * <p>사용처: 결제 내역 조회(M6, {@code PaymentService.getHistory})
 *
 * @param content       이번 페이지의 데이터 목록
 * @param page          현재 페이지 번호 (0부터 시작)
 * @param size          한 페이지 크기
 * @param totalElements 조건에 맞는 전체 데이터 개수
 * @param totalPages    전체 페이지 수
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {

    /** 스프링 {@link Page}를 이 응답 모양으로 옮겨 담는다. */
    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages()
        );
    }
}
