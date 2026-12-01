package com.kdt.nbe13152team07.user.service;

import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.entity.PaymentLinkStatus;
import com.kdt.nbe13152team07.payment.repository.PaymentLinkRepository;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.user.dto.MyProfileResponse;
import com.kdt.nbe13152team07.user.dto.MyProfileResponse.CurrentParticipation;
import com.kdt.nbe13152team07.user.dto.ParticipationFilter;
import com.kdt.nbe13152team07.user.dto.ParticipationSummaryResponse;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 회원 정보 업무 규칙
// 내 정보 조회, 닉네임 수정
@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;                        // 회원 조회, 닉네임 중복 검사  (대소문자 구분 없음 - DB collation)
    private final PaymentLinkRepository paymentLinkRepository;          // 통장 연결 여부
    private final ParticipationRepository participationRepository;      // 진행 중 참여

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

}
