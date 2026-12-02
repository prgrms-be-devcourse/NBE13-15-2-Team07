package com.kdt.nbe13152team07.user.controller;

import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.global.security.RefreshTokenCookie;
import com.kdt.nbe13152team07.user.dto.*;
import com.kdt.nbe13152team07.user.service.UserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

// 회원 API -> 내 정보 조회, 닉네임 수정, 회원 탈퇴
// 경로의 me = 토큰 주인 -> userId를 URL로 받지 않아 남의 정보를 조회 및 수정할 수 없음
// 토큰 없음 및 만료는 Security 필터에서 401로 먼저 걸러져서 여기까지 오지 않음
@RestController
@RequestMapping("/api/users/me")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;      // 업무 처리 서비스
    private final RefreshTokenCookie refreshTokenCookie;    // 탈퇴 시 refresh 쿠키 삭제

    // 내 정보 조회 -> 200 MyProfile
    @GetMapping
    // @AuthenticationPrincipal -> JWT 필터가 SecurityContext에 넣어 둔 LoginUser를 꺼냄 (인증된 요청만 도달 -> null 아님)
    public ResponseEntity<MyProfileResponse> getMyProfile(@AuthenticationPrincipal LoginUser loginUser) {
        return ResponseEntity.ok(userService.getMyProfile(loginUser.userId()));
    }

    // 닉네임 수정 -> 200 MyProfile (바뀐 닉네임 반영)
    // PostMapping이 아니라 PatchMapping인 이유
    //      -> PATCH는 이미 있는 회원 정보 중 일부(닉네임)만 수정
    //      -> PUT은 이 내용으로 통째로 교체하라는 의미 -> 본문에 회원 정보 전체를 보내야 하고, 빠진 필드는 비우라는 뜻이 됨
    //      -> POST는 생성의 의미가 강함 (두 번 보내면 두 번 실행될 수 있어 자동 재시도도 안 됨, 명세도 PATCH라 POST로 보내면 405)
    @PatchMapping
    public ResponseEntity<MyProfileResponse> changeNickname(
            @AuthenticationPrincipal LoginUser loginUser,
            // @Valid : @NotNull, @Nickname 검사 실행 스위치
            @Valid @RequestBody NicknameUpdateRequest request
    ) {
        return ResponseEntity.ok(userService.changeNickname(loginUser.userId(), request.nickname()));
    }

    // 내 방 참여 목록 -> 200 Page (최근 참여순)
    @GetMapping("/participations")
    public ResponseEntity<PageResponse<ParticipationSummaryResponse>> getMyParticipations(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam("status") ParticipationFilter status,
            // page, size 자동 생성 (yaml : 기본 20, 최대 50 / 음수 page는 0으로)
            Pageable pageable
    ) {
        return ResponseEntity.ok(userService.getMyParticipations(loginUser.userId(), status, pageable));
    }

    // 회원 탈퇴 -> 204 + refresh 쿠키 삭제
    @DeleteMapping
    public ResponseEntity<Void> withdraw(@AuthenticationPrincipal LoginUser loginUser) {

        // 서버 쪽 정리
        userService.withdraw(loginUser.userId());

        // 브라우저 쪽 정리
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.delete().toString())
                .build();

    }
    @GetMapping("/Tier")
    public ResponseEntity<TierResponse> getTier(@AuthenticationPrincipal LoginUser loginUser){
        TierResponse res=userService.findTier(loginUser.userId());
        return  ResponseEntity.ok(res);
    }

}
