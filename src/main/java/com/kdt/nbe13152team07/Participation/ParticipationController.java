package com.kdt.nbe13152team07.Participation;

import com.kdt.nbe13152team07.ChallengeResult.MyResultSummary;
import com.kdt.nbe13152team07.ChallengeResult.ResultResponse;
import com.kdt.nbe13152team07.ChallengeResult.ResultService;
import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Expense.ExpenseResponse;
import com.kdt.nbe13152team07.Expense.ExpenseService;
import com.kdt.nbe13152team07.Expense.ExpenseViewRequest;
import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.security.LoginUser;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/participations")
public class ParticipationController {
    private final ParticipationService participationService;
    private final ResultService resultService;
    @Autowired
    public ParticipationController(ParticipationService participationService,ResultService resultService) {
        this.participationService = participationService;
        this.resultService=resultService;
    }
    //P1 userId에 따른 대시보드 출력
    @GetMapping("/dashboard")
    public ResponseEntity<DashBoardResponse> dashBoard(@AuthenticationPrincipal LoginUser loginUser){
        DashBoardResponse dashboard=participationService.dashBoardResponse(loginUser.userId());
        return ResponseEntity.ok(dashboard);
    }
    //P2 챌린지 포기
    @PutMapping("/give-up")
    public ResponseEntity<ParticipationResponse> giveUp(@AuthenticationPrincipal LoginUser loginUser){
        ParticipationResponse response=participationService.giveUp(loginUser.userId());
        return ResponseEntity.ok(response);
    }
    //[명세외] 자신의 모든 결과 목록 조회
    @GetMapping("/me/results")
    public ResponseEntity<SliceResponse<MyResultSummary>> findMyResults(
            @AuthenticationPrincipal LoginUser loginUser,
            @RequestParam(defaultValue="0") int page,
            @RequestParam(defaultValue="20") int size){
        return ResponseEntity.ok(resultService.findMyResults(loginUser.userId(), page,size));
    }
    //S1 결과 단건 검색 조회(participation_id를 이용한 조회)
    @GetMapping("me/results/{participationId}")
    public ResponseEntity<ResultResponse> getMyResult(
            @AuthenticationPrincipal LoginUser loginUser,
            @PathVariable("participationId") Long participationId){
        return ResponseEntity.ok(resultService.getMyResultByParticipation(participationId, loginUser.userId()));
    }




}
