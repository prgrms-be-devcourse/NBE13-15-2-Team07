package com.kdt.nbe13152team07.Participation;

import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Expense.ExpenseResponse;
import com.kdt.nbe13152team07.Expense.ExpenseService;
import com.kdt.nbe13152team07.Expense.ExpenseViewRequest;
import com.kdt.nbe13152team07.global.common.PageResponse;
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
    @Autowired
    public ParticipationController(ParticipationService participationService, ExpenseService expenseService) {
        this.participationService = participationService;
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


}
