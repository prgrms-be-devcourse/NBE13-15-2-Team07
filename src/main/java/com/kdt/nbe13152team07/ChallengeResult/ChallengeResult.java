package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.room.Room;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name="challenge_result")
@Getter
@Setter
@NoArgsConstructor(access= AccessLevel.PROTECTED)
public class ChallengeResult {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Setter(AccessLevel.NONE)
    private Long Id;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="participation_id",nullable=false)
    private Participation participationId;

    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="room_id",nullable=false)
    private Room roomId;

    @Column(name="used_amount",nullable=false)
    private int used_amount;

    @Column(name="excluded_amount",nullable=false)
    private int excluded_amount;
    @Column(name="saved_amount",nullable=false)
    private int saved_amount;
    @Column(name="rank_no",nullable=false)
    private int rank;
    @Column(name="success",nullable=false)
    private boolean success;
    @Column(name="settled_at",nullable=false)
    private LocalDateTime settledAt;

    public ChallengeResult(Participation participationId, Room roomId, int used_amount, int excluded_amount, int saved_amount, int rank, boolean success, LocalDateTime settledAt) {
        this.participationId = participationId;
        this.roomId = roomId;
        this.used_amount = used_amount;
        this.excluded_amount = excluded_amount;
        this.saved_amount = saved_amount;
        this.rank = rank;
        this.success = success;
        this.settledAt = settledAt;
    }
}
