package com.kdt.nbe13152team07.user.service;

import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationService;
import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.global.security.RefreshTokenStore;
import com.kdt.nbe13152team07.global.security.oauth.KakaoUnlinkClient;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.payment.service.PaymentLinkService;
import com.kdt.nbe13152team07.room.*;
import com.kdt.nbe13152team07.user.dto.MyProfileResponse;
import com.kdt.nbe13152team07.user.dto.MyProfileResponse.CurrentParticipation;
import com.kdt.nbe13152team07.user.dto.ParticipationFilter;
import com.kdt.nbe13152team07.user.dto.ParticipationSummaryResponse;
import com.kdt.nbe13152team07.user.dto.TierResponse;
import com.kdt.nbe13152team07.user.entity.Tier;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;

// 회원 정보 업무 규칙
// 내 정보 조회, 닉네임 수정
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;                        // 회원 조회, 닉네임 중복 검사 (대소문자 구분 없음 - DB collation)
    private final PaymentLinkRepository paymentLinkRepository;          // 통장 연결 여부
    private final ParticipationRepository participationRepository;      // 진행 중 참여
    private final PaymentLinkService paymentLinkService;                // 탈퇴 시 통장 해제 (결제 도메인)
    private final RefreshTokenStore refreshTokenStore;                  // 탈퇴 시 refresh 폐기
    private final KakaoUnlinkClient kakaoUnlinkClient;                  // 탈퇴 시 카카오 연결 끊기
    private final RoomRepository roomRepository;                        // 참여 중인 방 상태 확인
    private final RoomLockFacade roomLockFacade;                        // 시작 전 방 참여 취소 (락 포함, 방 도메인)
    private final ParticipationService participationService;            // 진행 중 방 포기 (참여 도메인)
    private final Clock clock;                                          // 탈퇴 시각

    // 내 정보 조회
    // 회원 확인 후 통장 연결 여부, 진행 중 참여까지 모아서 반환
    @Transactional(readOnly = true)
    public MyProfileResponse getMyProfile(Long userId) {

        User user = findActiveUser(userId);

        return toMyProfile(user);

    }

    // 닉네임 수정 (매개변수의 닉네임은 Controller에서 @NotNull, @Nickname 검사를 통과한 값)
    @Transactional
    public MyProfileResponse changeNickname(Long userId, String nickname) {

        User user = findActiveUser(userId);
        // 검증기는 검사만 하므로 저장할 값의 공백은 여기서 제거
        String stripped = nickname.strip();

        // 1차 중복 검사 : 나를 제외하고 같은 닉네임이 있으면 409 (DB collation 기준 -> Kim과 kim은 같은 닉네임)
        if (userRepository.existsByNicknameAndIdNot(stripped, userId)) {
            throw new BusinessException(ErrorCode.NICKNAME_DUPLICATED);
        }

        // 엔티티 값만 변경 (UPDATE는 아직 안 나감)
        user.changeNickname(stripped);

        // UPDATE를 지금 바로 전송 -> 1차 검사를 통과했어도 UK 위반을 여기서 잡아 409로 변환
        // flush 없으면 커밋 시점(메서드 밖)에 예외가 나서 500이 됨
        try {
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(ErrorCode.NICKNAME_DUPLICATED);
        }

        return toMyProfile(user);

    }

    // 내 참여 목록 -> PageResponse (최근 참여순)
    @Transactional(readOnly = true)
    public PageResponse<ParticipationSummaryResponse> getMyParticipations(
            Long userId, ParticipationFilter filter, Pageable pageable) {

        // 반환값은 안 씀 -> 탈퇴 회원 차단 목적 (401 USER_WITHDRAWN)
        findActiveUser(userId);

        // 클라이언트의 sort 파라미터는 버리고 page, size만 사용 (sort=abc 같은 값이 쿼리에 붙어 500 나는 것 방지, 정렬은 쿼리에서 고정)
        Pageable unsorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());

        Page<ParticipationSummaryResponse> page =
                participationRepository.findMyParticipations(userId, filter.getStatuses(), unsorted);

        // Spring Page -> 명세의 5개 필드 응답
        return PageResponse.from(page);

    }

    // 회원 탈퇴 (soft delete : 회원, 참여, 지출, 통장 기록은 유지)
    // 순서 : 참여 정리 -> 통장 해제 -> 회원 탈퇴 처리 -> refresh 폐기 -> 카카오 연결 끊기
    // @Transactional 없음
    //      -> 참여 취소는 Redis 락 -> 커밋 -> 락 해제 순서여야 함 (바깥 트랜잭션이 있으면 커밋 전에 락이 풀림)
    //      -> 카카오 호출이 트랜잭션 안에 있으면 응답 대기 중 DB 커넥션을 붙잡음
    //      -> 단계마다 각자 트랜잭션, 중간에 실패하면 다시 탈퇴 요청 시 이어서 진행됨
    public void withdraw(Long userId) {

        // 활성 회원 확인 (이미 탈퇴면 -> 401 USER_WITHDRAWN)
        User user = findActiveUser(userId);
        // withdraw()가 kakao_id를 null로 지우기 전에 미리 꺼내 둠 (카카오 연결 끊기에 필요)
        String kakaoId = user.getKakaoId();

        // 진행 중 참여 정리
        cleanUpParticipation(userId);

        // 통장 연결 해제 -> 재가입 후 같은 통장을 다시 연결할 수 있게
        if (paymentLinkService.isLinked(userId)) {
            paymentLinkService.unlink(userId);
        }

        // 최신 상태로 다시 조회 -> 위 단계에서 다른 서비스가 바꾼 값을 덮어쓰지 않게
        User latest = findActiveUser(userId);
        // deleted_at 기록 + kakao_id NULL (CHECK 제약상 둘을 함께 변경)
        latest.withdraw(LocalDateTime.now(clock));
        // 트랜잭션이 없어 더티 체킹이 안 되기 때문에 직접 저장
        userRepository.save(latest);

        // refresh 폐기
        refreshTokenStore.delete(userId);

        // 카카오 연결 끊기
        kakaoUnlinkClient.unlink(userId, kakaoId);

    }

    // 활성 회원 조회
    // 없음 -> 404 USER_NOT_FOUND, 탈퇴 -> 401 USER_WITHDRAWN
    private User findActiveUser(Long userId) {

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        // 탈퇴 직후 남은 access로 들어온 요청을 막음
        if (user.isWithdrawn()) {
            throw new BusinessException(ErrorCode.USER_WITHDRAWN);
        }

        return user;

    }

    // 응답 조립 : 회원 정보 + 통장 연결 여부 + 진행 중 참여
    private MyProfileResponse toMyProfile(User user) {

        // ACTIVE 통장이 있을 때만 연결로 봄
        boolean paymentLinked =
                paymentLinkRepository.existsByUserIdAndStatus(user.getId(), PaymentLinkStatus.ACTIVE);

        // 진행 중 참여를 찾음 -> 있으면 응답 모양으로 바꾸고 없으면 null
        CurrentParticipation currentParticipation = participationRepository
                .findByActiveUserId(user.getId())
                .map(this::toCurrentParticipation)
                .orElse(null);

        return new MyProfileResponse(
                user.getId(),
                user.getNickname(),
                user.getProfileImageUrl(),
                user.getRole(),
                paymentLinked,
                currentParticipation
        );

    }

    // 참여 엔티티 -> 응답용 record 변환
    private CurrentParticipation toCurrentParticipation(Participation participation) {

        Room room = participation.getRoom();

        return new CurrentParticipation(
                participation.getId(),
                room.getId(),
                room.getTitle(),
                participation.getStatus(),
                room.getStatus()
        );

    }

    // 진행 중 참여 정리
    private void cleanUpParticipation(Long userId) {

        participationRepository.findRoomIdByActiveUserId(userId)
                .flatMap(roomRepository::findById)
                .ifPresent(room -> {
                    if (room.getStatus() == RoomStatus.RECRUITING) {
                        roomLockFacade.leave(room.getId(), userId);
                    } else if (room.getStatus() == RoomStatus.IN_PROGRESS) {
                        participationService.giveUp(userId);
                    }
                });

    }
    //user 포인트, 티어 조회
    @Transactional(readOnly = true)
    public TierResponse findTier(Long userId){
        User user=userRepository.findById(userId).orElseThrow(()-> new BusinessException(ErrorCode.USER_NOT_FOUND));
        int score=user.getTierScore();
        Tier tier=user.getTier();
        return new TierResponse(score,tier);

    }

}
