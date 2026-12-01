package com.kdt.nbe13152team07.room;

import com.kdt.nbe13152team07.ChallengeResult.RankingEntry;
import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.Participation.ParticipationResponse;
import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.security.LoginUser;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/rooms")
public class RoomController {

    private final RoomService roomService;
    private final RoomLockFacade roomLockFacade;
    private final ResultService resultService;

    public RoomController(RoomService roomService, RoomLockFacade roomLockFacade, ResultService resultService) {
        this.roomService = roomService;
        this.roomLockFacade = roomLockFacade;
        this.resultService = resultService;
    }

    // R2 방 만들기
    @PostMapping
    public ResponseEntity<RoomCreatedResponse> create(
            @AuthenticationPrincipal LoginUser loginUser,
            @Valid @RequestBody RoomCreateRequest request) {

        RoomCreatedResponse response = roomLockFacade.create(loginUser.userId(), request);

        //  201 Created 로 응답
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/{roomId}")
    public ResponseEntity<RoomDetailResponse> getDetail(@PathVariable("roomId") Long roomId,
                                                        @AuthenticationPrincipal LoginUser loginUser) {


        Long userId = (loginUser == null) ? null : loginUser.userId();

        RoomDetailResponse response = roomService.getDetail(roomId, userId);

        return ResponseEntity.ok(response);
    }

    // R6 방 참여
    @PostMapping("/participants")
    public ResponseEntity<ParticipationResponse> join(
            @AuthenticationPrincipal LoginUser loginUser,
            @Valid @RequestBody RoomJoinRequest request) {

        ParticipationResponse response = roomLockFacade.join(loginUser.userId(), request);

        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    // R8 참여자 목록 (멤버만)
    @GetMapping("/{roomId}/participants")
    public ResponseEntity<List<MemberResponse>> getMembers(
            @PathVariable("roomId") Long roomId,
            @AuthenticationPrincipal LoginUser loginUser) {

        List<MemberResponse> response = roomService.getMembers(roomId, loginUser.userId());

        return ResponseEntity.ok(response);
    }

    // R1 방 만들기 선택지 (공개)
    @GetMapping("/options")
    public ResponseEntity<RoomOptionsResponse> getOptions() {
        return ResponseEntity.ok(roomService.getOptions());
    }

    // R3 모집 중인 공개 방 목록 (공개)
    @GetMapping
    public ResponseEntity<SliceResponse<RoomSummaryResponse>> getRecruitingRooms(
            @RequestParam(value = "periodType", required = false) PeriodType periodType,
            @RequestParam(value = "budgetLimit", required = false) Integer budgetLimit,
            Pageable pageable) {

        return ResponseEntity.ok(roomService.getRecruitingRooms(periodType, budgetLimit, pageable));
    }


    // R7 시작 전 참여 취소 (멤버만)
    @DeleteMapping("/{roomId}/participants/me")
    public ResponseEntity<Void> leave(
            @PathVariable("roomId") Long roomId,
            @AuthenticationPrincipal LoginUser loginUser) {

        roomLockFacade.leave(roomId, loginUser.userId());

        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{roomId}/ranking")
    public ResponseEntity<PageResponse<RankingEntry>> getRanking(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable Long roomId,
            @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size){
        return ResponseEntity.ok(resultService.getRanking(roomId,loginUser.userId(),page,size));
    }


}