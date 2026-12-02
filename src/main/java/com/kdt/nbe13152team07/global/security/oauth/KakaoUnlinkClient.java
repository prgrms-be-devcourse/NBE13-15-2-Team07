package com.kdt.nbe13152team07.global.security.oauth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;

// 카카오 연결 끊기 : Admin 키로 카카오에 "이 회원과 우리 앱 연결 해제" 요청
// 실패해도 예외를 던지지 않고 로그만 남김 -> 카카오 장애로 탈퇴가 막히지 않게 하기 위해서 (우리 쪽 탈퇴는 이미 끝난 뒤 호출)
// 연결이 남아도 재로그인 시 kakao_id가 NULL이라 새 회원으로 가입되어 데이터가 섞이지 않음
@Slf4j
@Component
public class KakaoUnlinkClient {

    // 응답 대기 최대 3초로 제한 (기본값은 무한 대기)
    private static final Duration TIMEOUT = Duration.ofSeconds(3);

    private final RestClient restClient;        // 외부 HTTP 호출 도구
    private final String adminKey;              // 카카오 Admin 키
    private final String unlinkUri;             // https://kapi.kakao.com/v1/user/unlink

    // RestClient.Builder는 스프링 부트가 공통 설정을 넣어 둔 빌더
    public KakaoUnlinkClient(
            RestClient.Builder builder,
            @Value("${kakao.admin-key}") String adminKey,
            @Value("${kakao.unlink-uri}") String unlinkUri) {

        // 연결, 읽기 타임아웃 설정
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(TIMEOUT);
        requestFactory.setReadTimeout(TIMEOUT);

        this.restClient = builder.requestFactory(requestFactory).build();
        this.adminKey = adminKey;
        this.unlinkUri = unlinkUri;
    }

    // userId : 로그용, kakaoId : 카카오에 보낼 대상
    public void unlink(Long userId, String kakaoId) {

        if (kakaoId == null) {
            return;
        }

        // 카카오 API는 form 형식 : target_id_type=user_id&target_id={카카오 회원번호}
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("target_id_type", "user_id");
        form.add("target_id", kakaoId);

        try {
            restClient.post()
                    .uri(unlinkUri)
                    .header(HttpHeaders.AUTHORIZATION, "KakaoAK " + adminKey)   // Admin 키 인증 형식
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve() // 4xx, 5xx면 예외
                    .toBodilessEntity();    // 본문은 필요 없고 성공 여부만
        } catch (RestClientException e) {
            // 카카오 오류, 연결 실패, 타임아웃 모두 여기로 -> 탈퇴는 유지하고 로그만
            log.warn("카카오 연결 끊기 실패 userId={}: {}", userId, e.getMessage());
        }


    }



}
