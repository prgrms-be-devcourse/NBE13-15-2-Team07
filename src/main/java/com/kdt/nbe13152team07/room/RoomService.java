package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Categories.CategoriesRepository;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationResponse;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.service.PaymentLinkService;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class RoomService {

    // 정산 단계에서 "참여자"로 치는 상태 (참여 취소는 행이 지워지고, ROOM_CANCELED는 취소된 방)
    private static final List<ParticipationStatus> SETTLED_MEMBER_STATUSES =
            List.of(ParticipationStatus.ACTIVE, ParticipationStatus.COMPLETED, ParticipationStatus.GIVEN_UP);

    private final RoomRepository roomRepository;
    private final StartDatePolicy startDatePolicy;
    private final InviteCodeGenerator inviteCodeGenerator;
    private static final int MAX_TITLE_LENGTH = 30;
    private final ParticipationRepository participationRepository;
    private final CategoriesRepository categoriesRepository;
    private final PaymentLinkService paymentLinkService;
    private final UserRepository userRepository;
    private final Clock clock;
    private final RoomOptionsCache roomOptionsCache;


    public RoomService(RoomRepository roomRepository,
                       StartDatePolicy startDatePolicy,
                       InviteCodeGenerator inviteCodeGenerator,
                       ParticipationRepository participationRepository,
                       CategoriesRepository categoriesRepository,
                       PaymentLinkService paymentLinkService,
                       UserRepository userRepository,
                       Clock clock,
                       RoomOptionsCache roomOptionsCache
    ) {
        this.roomRepository = roomRepository;
        this.startDatePolicy = startDatePolicy;
        this.inviteCodeGenerator = inviteCodeGenerator;
        this.participationRepository = participationRepository;
        this.categoriesRepository = categoriesRepository;
        this.paymentLinkService = paymentLinkService;
        this.userRepository = userRepository;
        this.clock = clock;
        this.roomOptionsCache = roomOptionsCache;

    }

    @Transactional
    public RoomCreatedResponse create(Long userId, RoomCreateRequest request) {

        // ===== 400: 입력 검사 (DTO가 못 하는 것) =====

        String title = request.title().strip();
        if (title.isEmpty() || title.length() > MAX_TITLE_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        PeriodType periodType = request.periodType();
        if (!periodType.isAllowedBudget(request.budgetLimit())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        LocalDate startDate = request.startDate();
        if (!startDatePolicy.isAllowed(startDate)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }


        List<Long> requestedIds = request.excludedCategoryIds();
        Set<Long> excludedCategoryIds = new HashSet<>(requestedIds);
        if (excludedCategoryIds.size() != requestedIds.size()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        List<Categories> categories = categoriesRepository.findAllById(excludedCategoryIds);
        if (categories.size() != excludedCategoryIds.size()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        for (Categories category : categories) {
            if (!category.getExcludable()) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        // ===== 409: 상태 검사 =====

        // 409: 통장 연결 필수 [명세 결정 필요 2]
        if (!paymentLinkService.isLinked(userId)) {
            throw new BusinessException(ErrorCode.PAYMENT_LINK_REQUIRED);
        }

        if (participationRepository.existsByUserIdAndStatus(userId, ParticipationStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.ALREADY_PARTICIPATING);
        }

        if (!user.canJoin(LocalDate.now(clock))) {
            throw new BusinessException(ErrorCode.REJOIN_NOT_ALLOWED_YET);
        }

        // ===== 저장 =====

        LocalDate endDate = periodType.endDateFrom(startDate);

        String inviteCode = null;
        if (request.visibility() == Visibility.PRIVATE) {
            inviteCode = inviteCodeGenerator.generate();
        }

        Room room = new Room(
                title,
                periodType,
                request.visibility(),
                request.budgetLimit(),
                request.maxMembers(),
                startDate,
                endDate,
                inviteCode,
                excludedCategoryIds
        );
        roomRepository.save(room);

        Participation participation = new Participation(user, room, LocalDateTime.now(clock));
        participationRepository.save(participation);

        // ===== 응답 =====

        return new RoomCreatedResponse(
                room.getId(),
                participation.getId(),
                room.getStatus(),
                room.getStartDate(),
                room.getEndDate(),
                room.getInviteCode()
        );
    }


    @Transactional(readOnly = true)
    public RoomDetailResponse getDetail(Long roomId, Long userId) {


        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ROOM_NOT_FOUND));


        // 정산 후에는 참여가 COMPLETED/GIVEN_UP 으로 바뀌므로 상태와 상관없이 "참여 기록이 있는가"로 판단
        // (참여 취소한 사람은 행이 지워져 멤버가 아님)
        boolean isMember = userId != null
                && Boolean.TRUE.equals(participationRepository.existsByRoomIdAndUserId(roomId, userId));


        if (room.getVisibility() == Visibility.PRIVATE && !isMember) {
            throw new BusinessException(ErrorCode.NOT_ROOM_MEMBER);
        }


        long memberCount = countMembers(room);

        // 만든 사람 = 가장 먼저 참여한 사람
        RoomDetailResponse.Creator creator = participationRepository.findFirstByRoomIdOrderByIdAsc(roomId)
                .map(p -> new RoomDetailResponse.Creator(p.getUser().getId(), p.getUser().getNickname()))
                .orElse(null);
        boolean isCreator = userId != null && creator != null && userId.equals(creator.userId());


        List<RoomDetailResponse.ExcludedCategory> excludedCategories = new ArrayList<>();
        for (Categories category : categoriesRepository.findAllById(room.getExcludedCategoryIds())) {
            excludedCategories.add(new RoomDetailResponse.ExcludedCategory(
                    category.getId(),
                    category.getName()));
        }


        String inviteCode = isMember ? room.getInviteCode() : null;


        return new RoomDetailResponse(
                room.getId(), room.getTitle(), room.getPeriodType(), room.getBudgetLimit(),
                room.getStartDate(), room.getEndDate(), room.getVisibility(), room.getStatus(),
                memberCount, room.getMaxMembers(), excludedCategories,
                creator,
                isMember,
                isCreator,
                inviteCode
        );
    }
    // 방 인원: 모집·진행 중에는 지금 참여 중인 사람, 정산 단계에는 끝까지 한 사람 + 포기한 사람
    private long countMembers(Room room) {
        if (room.getStatus() == RoomStatus.SETTLING || room.getStatus() == RoomStatus.SETTLED) {
            return participationRepository.countByRoomIdAndStatusIn(room.getId(), SETTLED_MEMBER_STATUSES);
        }
        return participationRepository.countByRoomIdAndStatus(room.getId(), ParticipationStatus.ACTIVE);
    }

    @Transactional
    public ParticipationResponse join(Long userId, RoomJoinRequest request) {

        // ===== 400: roomId 와 inviteCode 중 정확히 하나 =====
        boolean hasRoomId = request.roomId() != null;
        boolean hasInviteCode = request.inviteCode() != null;
        if (hasRoomId == hasInviteCode) {          // 둘 다 있거나, 둘 다 없으면
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }

        // ===== 404: 방 찾기, 회원 찾기 =====
        Room room;
        if (hasRoomId) {
            room = roomRepository.findById(request.roomId())
                    .orElseThrow(() -> new BusinessException(ErrorCode.ROOM_NOT_FOUND));
        } else {
            room = roomRepository.findByInviteCode(request.inviteCode())
                    .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_INVITE_CODE));
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ErrorCode.USER_NOT_FOUND));

        // ===== 403: 비공개 방은 초대 코드로만 =====
        if (hasRoomId && room.getVisibility() == Visibility.PRIVATE) {
            throw new BusinessException(ErrorCode.INVITE_CODE_REQUIRED);
        }

        // ===== 409: 상태 검사 =====
        LocalDate today = LocalDate.now(clock);

        if (!paymentLinkService.isLinked(userId)) {
            throw new BusinessException(ErrorCode.PAYMENT_LINK_REQUIRED);
        }
        if (room.getStatus() != RoomStatus.RECRUITING || !today.isBefore(room.getStartDate())) {
            throw new BusinessException(ErrorCode.ROOM_NOT_RECRUITING);
        }
        if (participationRepository.existsByUserIdAndStatus(userId, ParticipationStatus.ACTIVE)) {
            throw new BusinessException(ErrorCode.ALREADY_PARTICIPATING);
        }
        if (!user.canJoin(today)) {
            throw new BusinessException(ErrorCode.REJOIN_NOT_ALLOWED_YET);
        }
        long memberCount = participationRepository.countByRoomIdAndStatus(room.getId(), ParticipationStatus.ACTIVE);
        if (memberCount >= room.getMaxMembers()) {
            throw new BusinessException(ErrorCode.ROOM_FULL);
        }


        // ===== 저장 =====
        Participation participation = new Participation(user, room, LocalDateTime.now(clock));
        participationRepository.save(participation);

        // ===== 응답 =====
        return new ParticipationResponse(
                participation.getId(),
                room.getId(),
                participation.getStatus(),
                participation.getJoinedAt().atZone(clock.getZone()).toOffsetDateTime(),
                null,
                null
        );
    }

    // R8 참여자 목록 (멤버만)
    @Transactional(readOnly = true)
    public List<MemberResponse> getMembers(Long roomId, Long userId) {

        // 404: 방이 있는지
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ROOM_NOT_FOUND));

        // 403: 이 방 멤버인지 (정산 후 COMPLETED·GIVEN_UP 참여자도 포함, 참여 취소한 사람은 행이 지워져 제외)
        if (!Boolean.TRUE.equals(participationRepository.existsByRoomIdAndUserId(roomId, userId))) {
            throw new BusinessException(ErrorCode.NOT_ROOM_MEMBER);
        }

        // 참여자 목록: 모집·진행 중에는 지금 참여 중인 사람, 정산 단계에는 끝까지 한 사람 + 포기한 사람
        List<ParticipationStatus> statuses =
                (room.getStatus() == RoomStatus.SETTLING || room.getStatus() == RoomStatus.SETTLED)
                        ? SETTLED_MEMBER_STATUSES : List.of(ParticipationStatus.ACTIVE);
        List<Participation> participations =
                participationRepository.findAllByRoomIdAndStatusInOrderByJoinedAtAscIdAsc(roomId, statuses);

        Long creatorUserId = participationRepository.findFirstByRoomIdOrderByIdAsc(roomId)
                .map(p -> p.getUser().getId()).orElse(null);

        List<MemberResponse> members = new ArrayList<>();
        for (Participation participation : participations) {
            User user = participation.getUser();
            members.add(new MemberResponse(user.getId(), user.getNickname(),
                    creatorUserId != null && creatorUserId.equals(user.getId())));
        }
        return members;
    }

    // R1 방 만들기 선택지 (공개, 로그인 불필요)
    @Transactional(readOnly = true)
    public RoomOptionsResponse getOptions() {

        // ①② 기간 + 제외 가능 카테고리 (Redis 캐시)
        RoomStaticOptions staticOptions = roomOptionsCache.load();
        List<RoomOptionsResponse.Period> periods = staticOptions.periods();
        List<RoomOptionsResponse.ExcludableCategory> excludableCategories = staticOptions.excludableCategories();

        // ③ 시작일 범위 (내일 ~ 14일 뒤)
        RoomOptionsResponse.StartDateRange startDateRange =
                new RoomOptionsResponse.StartDateRange(startDatePolicy.earliest(), startDatePolicy.latest());

        return new RoomOptionsResponse(periods, excludableCategories, startDateRange);
    }

    // R3 모집 중인 공개 방 목록 (공개)
    @Transactional(readOnly = true)
    public SliceResponse<RoomSummaryResponse> getRecruitingRooms(PeriodType periodType,
                                                                 Integer budgetLimit,
                                                                 Pageable pageable) {
        // 1) 모집 중인 공개 방 목록 조회
        Slice<Room> rooms = roomRepository.findRecruitingRooms(
                RoomStatus.RECRUITING, Visibility.PUBLIC, LocalDate.now(clock),
                periodType, budgetLimit, pageable);

        // 2) 이번 페이지 방들의 id 모으기
        List<Long> roomIds = new ArrayList<>();
        for (Room room : rooms) {
            roomIds.add(room.getId());
        }

        // 3) 참여자 수를 한 번에 조회 (방마다 COUNT → 1번)
        //    [방 id, 개수] 목록 → Map<방 id, 개수>  (방이 없으면 빈 Map → 모두 0)
        Map<Long, Long> memberCounts = new HashMap<>();
        if (!roomIds.isEmpty()) {
            List<Object[]> counts = participationRepository.countActiveByRoomIds(roomIds, ParticipationStatus.ACTIVE);
            for (Object[] row : counts) {
                memberCounts.put((Long) row[0], (Long) row[1]);
            }
        }

        // 4) 모든 방의 제외 카테고리 id를 하나로 모으기 (겹치는 id는 한 번만)
        Set<Long> categoryIds = new HashSet<>();
        for (Room room : rooms) {
            categoryIds.addAll(room.getExcludedCategoryIds());
        }

        // 5) 카테고리 이름을 한 번에 조회 → Map<카테고리 id, 이름>
        Map<Long, String> categoryNames = new HashMap<>();
        if (!categoryIds.isEmpty()) {
            for (Categories category : categoriesRepository.findAllById(categoryIds)) {
                categoryNames.put(category.getId(), category.getName());
            }
        }

        // 6) 만든 사람 닉네임을 한 번에 조회 (방마다 조회하지 않음)
        Map<Long, String> creatorNicknames = new HashMap<>();
        if (!roomIds.isEmpty()) {
            for (Participation p : participationRepository.findCreatorParticipations(roomIds)) {
                creatorNicknames.put(p.getRoom().getId(), p.getUser().getNickname());
            }
        }

        // 7) 방 하나하나를 응답 한 줄로 바꾸기
        Slice<RoomSummaryResponse> summaries = rooms.map(room ->
                toSummary(room, memberCounts, categoryNames, creatorNicknames.get(room.getId())));

        return SliceResponse.from(summaries);
    }

    // 방 하나 → R3 목록의 한 줄 (참여자 수·카테고리 이름은 미리 모아 둔 Map에서 꺼냄)
    private RoomSummaryResponse toSummary(Room room, Map<Long, Long> memberCounts, Map<Long, String> categoryNames,
                                          String creatorNickname) {
        long memberCount = memberCounts.getOrDefault(room.getId(), 0L);

        // 제외 카테고리 이름: DB 조회 대신 미리 만든 Map에서 꺼내기
        List<String> excludedCategoryNames = new ArrayList<>();
        for (Long categoryId : room.getExcludedCategoryIds()) {
            excludedCategoryNames.add(categoryNames.get(categoryId));
        }

        return new RoomSummaryResponse(
                room.getId(), room.getTitle(), room.getPeriodType(), room.getBudgetLimit(),
                room.getStartDate(), memberCount, room.getMaxMembers(),
                excludedCategoryNames,
                creatorNickname
        );
    }

    // 스케줄러 ①: 시작일이 된 모집 중인 방의 id만 모으기
    @Transactional(readOnly = true)
    public List<Long> findRoomIdsToStart(LocalDate today) {
        List<Long> ids = new ArrayList<>();
        for (Room room : roomRepository.findAllByStatusAndStartDateLessThanEqual(RoomStatus.RECRUITING, today)) {
            ids.add(room.getId());
        }
        return ids;
    }

    // 스케줄러 ②: 방 하나 처리 (방마다 트랜잭션)
    @Transactional
    public void startRoom(Long roomId, LocalDate today) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ROOM_NOT_FOUND));

        // 이미 다른 실행이 처리했으면 건너뜀 (멱등)
        if (room.getStatus() != RoomStatus.RECRUITING) {
            return;
        }

        long memberCount = participationRepository.countByRoomIdAndStatus(roomId, ParticipationStatus.ACTIVE);
        if (memberCount >= 2) {
            room.start();
        } else {
            room.delete();
            List<Participation> remaining =
                    participationRepository.findAllByRoomIdAndStatusOrderByJoinedAtAsc(roomId, ParticipationStatus.ACTIVE);
            for (Participation participation : remaining) {
                participation.setStatus(ParticipationStatus.ROOM_CANCELED);
            }
        }
    }

    // R7 시작 전 참여 취소
    @Transactional
    public void leave(Long roomId, Long userId) {
        Room room = roomRepository.findById(roomId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ROOM_NOT_FOUND));

        Participation participation = participationRepository
                .findByRoomIdAndUserIdAndStatus(roomId, userId, ParticipationStatus.ACTIVE)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_ROOM_MEMBER));

        LocalDate today = LocalDate.now(clock);
        if (room.getStatus() != RoomStatus.RECRUITING || !today.isBefore(room.getStartDate())) {
            throw new BusinessException(ErrorCode.ROOM_NOT_RECRUITING);
        }

        // ① 참여 행 삭제 (UNIQUE(user_id, room_id) 때문에 상태 변경 대신 삭제 — 멘토링 답에 따라 바뀔 수 있음)
        participationRepository.delete(participation);

        // ② 다음 날부터 재참여 가능
        participation.getUser().restrictRejoin(today);

        // ③ 남은 사람이 0명이면 방 닫기
        if (participationRepository.countByRoomIdAndStatus(roomId, ParticipationStatus.ACTIVE) == 0) {
            room.delete();
        }
    }
}