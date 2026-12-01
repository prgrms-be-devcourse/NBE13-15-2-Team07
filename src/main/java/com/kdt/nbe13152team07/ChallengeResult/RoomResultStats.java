package com.kdt.nbe13152team07.ChallengeResult;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.OffsetDateTime;

@Entity
@Table(name="room_result_stats")
@Getter
@NoArgsConstructor(access=AccessLevel.PROTECTED)
public class RoomResultStats {
    @Id
    @Column(name = "room_id")
    private Long roomId;

    @Column(name = "ranked_count", nullable = false)
    private int rankedCount;

    @Column(name = "max_used")
    private Integer maxUsed;

    @Column(name = "min_used")
    private Integer minUsed;

    @Column(name = "average_used")
    private Integer averageUsed;

    @Column(name = "median_used")
    private Integer medianUsed;

    @Column(name = "settled_at", nullable = false)
    private OffsetDateTime settledAt;

    private RoomResultStats(Long roomId, int rankedCount, Integer maxUsed, Integer minUsed,
                            Integer averageUsed, Integer medianUsed, OffsetDateTime settledAt) {
        this.roomId = roomId;
        this.rankedCount = rankedCount;
        this.maxUsed = maxUsed;
        this.minUsed = minUsed;
        this.averageUsed = averageUsed;
        this.medianUsed = medianUsed;
        this.settledAt = settledAt;
    }
    // 반영자가 있을 때
    public static RoomResultStats of(Long roomId, int rankedCount, int maxUsed, int minUsed,
                                     int averageUsed, int medianUsed, OffsetDateTime settledAt) {
        return new RoomResultStats(roomId, rankedCount, maxUsed, minUsed, averageUsed, medianUsed, settledAt);
    }

    // 반영자 0명 → 통계 전부 null
    public static RoomResultStats empty(Long roomId, OffsetDateTime settledAt) {
        return new RoomResultStats(roomId, 0, null, null, null, null, settledAt);
    }
}
