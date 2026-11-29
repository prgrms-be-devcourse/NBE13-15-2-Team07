package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.user.entity.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ParticipationRepository extends JpaRepository<Participation, Long> {

    long countByRoomIdAndStatus(Long roomId, ParticipationStatus status);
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


    Long user(User user);
    @Query("""
        select new com.kdt.nbe13152team07.Participation.ExpenseSummary(
            coalesce(sum(case when e.categoryId.id in :excludedIds then 0 else e.amount end), 0L),
            coalesce(sum(case when e.categoryId.id in :excludedIds then e.amount else 0 end), 0L)
        )
        from Expense e
        where e.participationId = :participation
          and e.canceledAt is null
        """)
    ExpenseSummary summarize(@Param("participation") Participation participation,
                             @Param("excludedIds") Collection<Long> excludedIds);
}
