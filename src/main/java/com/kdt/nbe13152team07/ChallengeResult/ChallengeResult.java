package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.room.Room;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;

@Entity
@Table(name="challenge_result")
@Getter
@Setter
@NoArgsConstructor(access= AccessLevel.PROTECTED)
public class ChallengeResult {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "participation_id", nullable = false)
    private Participation participation;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    private Room room;

    @Column(name = "used_amount", nullable = false)
    private int usedAmount;

    @Column(name = "excluded_amount", nullable = false)
    private int excludedAmount;

    @Column(name = "saved_amount", nullable = false)
    private int savedAmount;

    @Column(name = "ranked", nullable = false)
    private boolean ranked;

    @Column(name = "rank_no")
    private Integer rankNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "excluded_reason", length = 20)
    private ExcludedReason excludedReason;

    @Column(name = "settled_at", nullable = false)
    private OffsetDateTime settledAt;


    private ChallengeResult(Participation participation, int usedAmount, int excludedAmount,
                            int savedAmount, boolean ranked, Integer rankNo,
                            ExcludedReason excludedReason, OffsetDateTime settledAt) {
        this.participation = participation;
        this.room = participation.getRoom();   // 참여의 방을 그대로 → 복합 FK와 항상 일치
        this.usedAmount = usedAmount;
        this.excludedAmount = excludedAmount;
        this.savedAmount = savedAmount;
        this.ranked = ranked;
        this.rankNo = rankNo;
        this.excludedReason = excludedReason;
        this.settledAt = settledAt;
    }
    // 순위 반영자
    public static ChallengeResult ranked(Participation participation, int usedAmount, int excludedAmount,
                                         int savedAmount, int rankNo, OffsetDateTime settledAt) {
        return new ChallengeResult(participation, usedAmount, excludedAmount, savedAmount,
                true, rankNo, null, settledAt);
    }

    // 순위 제외자
    public static ChallengeResult excluded(Participation participation, int usedAmount, int excludedAmount,
                                           int savedAmount, ExcludedReason reason, OffsetDateTime settledAt) {
        return new ChallengeResult(participation, usedAmount, excludedAmount, savedAmount,
                false, null, reason, settledAt);
    }
}
