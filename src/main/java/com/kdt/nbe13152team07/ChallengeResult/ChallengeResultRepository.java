package com.kdt.nbe13152team07.ChallengeResult;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface ChallengeResultRepository extends JpaRepository<ChallengeResult,Long> {
    //사용자의 결과 전부 불러오기
    @Query("""
select r from ChallengeResult r join fetch r.room join r.participation p where p.user.id= :userId order by r.settledAt desc, r.id desc
""")
    Slice<ChallengeResult> findAllByUserId(@Param("userId") Long userId,Pageable pageable);

Optional<ChallengeResult> findByParticipationId(Long participationId);
    @Query("""
        select r from ChallengeResult r join r.participation p where r.room.id= :roomId and p.user.id= :userId
        """)
Optional<ChallengeResult> findMyResult(@Param("roomId") Long roomId,
                                       @Param("userId") Long userId);
    // S2: 순위 반영자만, 순위순
    @Query(value = """
            select r from ChallengeResult r
            join fetch r.participation p
            join fetch p.user
            where r.room.id = :roomId and r.ranked = true
            order by r.rankNo asc, r.id asc
            """,
            countQuery = """
            select count(r) from ChallengeResult r
            where r.room.id = :roomId and r.ranked = true
            """)
    Page<ChallengeResult> findRanking(@Param("roomId") Long roomId, Pageable pageable);
}
