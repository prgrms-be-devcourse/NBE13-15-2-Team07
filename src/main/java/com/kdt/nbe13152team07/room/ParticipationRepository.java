package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.user.dto.ParticipationSummaryResponse;
import com.kdt.nbe13152team07.user.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ParticipationRepository extends JpaRepository<Participation, Long> {

    long countByRoomIdAndStatus(Long roomId, ParticipationStatus status);
    List<Participation> findByRoomId(Long roomId);
    List<Participation> findByRoomIdAndStatus(Long roomId,ParticipationStatus status);
    boolean existsById(Long id);
    boolean existsByRoomIdAndUserIdAndStatus(Long roomId, Long userId, ParticipationStatus status);

    // 이 사람이 이 상태로 참여한 게 있는가 (방 상관없이)
    boolean existsByUserIdAndStatus(Long userId, ParticipationStatus status);
    //activeuser로 찾기
    Optional<Participation> findByActiveUserId(Long userId);

    // R8: 이 방에서 이 상태인 참여자들을 참여한 순서대로, 회원 정보와 함께 한 번에
    @EntityGraph(attributePaths = "user")
    List<Participation> findAllByRoomIdAndStatusOrderByJoinedAtAsc
    (Long roomId, ParticipationStatus status);

    //액티브 userid를 이용해 roomid를 구함
    @Query("select p.room.id from Participation p where p.activeUserId= :userId")
    Optional<Long> findRoomIdByActiveUserId(@Param("userId")Long userId);
    //roomId,userId로 participation 존재 유무 확인
    Boolean existsByRoomIdAndUserId(Long roomId,Long userId);

    // 정산 단계(SETTLING/SETTLED)에서 인원 세기: 끝까지 한 사람 + 포기한 사람
    long countByRoomIdAndStatusIn(Long roomId, Collection<ParticipationStatus> statuses);

    // 참여자 목록 (참여 순, 같은 시각이면 id 순)
    @EntityGraph(attributePaths = "user")
    List<Participation> findAllByRoomIdAndStatusInOrderByJoinedAtAscIdAsc(Long roomId, Collection<ParticipationStatus> statuses);

    // 방 만든 사람 = 가장 먼저 참여한 사람 (방 테이블에 만든 사람 컬럼이 없음)
    @EntityGraph(attributePaths = "user")
    Optional<Participation> findFirstByRoomIdOrderByIdAsc(Long roomId);

    // 여러 방의 만든 사람을 한 번에 (방마다 가장 작은 participation id)
    @Query("select p from Participation p join fetch p.user where p.id in "
            + "(select min(p2.id) from Participation p2 where p2.room.id in :roomIds group by p2.room.id)")
    List<Participation> findCreatorParticipations(@Param("roomIds") Collection<Long> roomIds);
    Long user(User user);
    //제외금액과 사용금액으로 나누어 계산
    @Query("""
        select new com.kdt.nbe13152team07.Participation.ExpenseSummary(
            cast(coalesce(sum(case when e.categoryId.id in :excludedIds then 0 else e.amount end), 0L)as Integer),
            cast(coalesce(sum(case when e.categoryId.id in :excludedIds then e.amount else 0 end), 0L)as Integer)
        )
        from Expense e
        where e.participationId = :participation
          and e.canceledAt is null
        """)
    ExpenseSummary summarize(@Param("participation") Participation participation,
                             @Param("excludedIds") Collection<Long> excludedIds);


    // R7: 이 방에서 이 사람의, 이 상태인 참여 하나
    Optional<Participation> findByRoomIdAndUserIdAndStatus(Long roomId, Long userId, ParticipationStatus status);

    // [U3] 내 참여 목록 : 참여 + 방 + 정산 결과(없을 수 있어 LEFT JOIN)를 DTO로 한 번에 조회
    // 정산 결과는 진행 중, 포기 참여에는 없어서 LEFT JOIN
    // select new의 값 순서와 타입은 ParticipationSummaryResponse의 10개짜리 생성자와 같아야 함
    // JPQL은 컬럼명이 아니라 엔티티 필드명 사용
    // 정렬 : 최근 참여순, 같은 시각이면 id로 확정 (페이지 넘길 때 중복 및 누락 방지)
    // countQuery : 개수는 참여만 세면 되므로 조인 없이 따로 작성
    @Query(value = """
            select new com.kdt.nbe13152team07.user.dto.ParticipationSummaryResponse(
                p.id, r.id, r.title, r.periodType, r.budgetLimit, r.startDate, r.endDate,
                p.status, cr.rankNo, cr.savedAmount)
            from Participation p
                join p.room r
                left join ChallengeResult cr on cr.participation = p
            where p.user.id = :userId and p.status in :statuses
            order by p.joinedAt desc, p.id desc
            """,
            countQuery = """
            select count(p) from Participation p
            where p.user.id = :userId and p.status in :statuses
            """)
    Page<ParticipationSummaryResponse> findMyParticipations(@Param("userId") Long userId,
                                                            @Param("statuses") Collection<ParticipationStatus> statuses,
                                                            Pageable pageable);

    // R3 목록: 여러 방의 참여자 수를 한 번에 (결과 한 줄 = [방 id, 참여자 수])
    // 참여자가 0명인 방은 결과에 없음 → 서비스에서 기본값 0
    @Query("""
        select p.room.id, count(p)
        from Participation p
        where p.room.id in :roomIds
          and p.status = :status
        group by p.room.id
        """)
    List<Object[]> countActiveByRoomIds(@Param("roomIds") Collection<Long> roomIds,
                                        @Param("status") ParticipationStatus status);


}
