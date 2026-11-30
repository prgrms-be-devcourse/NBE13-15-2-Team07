package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Categories.Categories;
import com.kdt.nbe13152team07.Expense.ExpenseRepository;
import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomRepository;
import com.kdt.nbe13152team07.room.RoomStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

@Service
public class ResultService {
private final RoomRepository roomRepository;
private final ParticipationRepository participationRepository;
private final ChallengeResultRepository challengeResultRepository;
private final Clock clock;

    @Autowired
    public ResultService(RoomRepository roomRepository, ParticipationRepository participationRepository, ChallengeResultRepository challengeResultRepository, Clock clock) {

        this.roomRepository = roomRepository;
        this.participationRepository = participationRepository;
        this.challengeResultRepository=challengeResultRepository;
        this.clock = clock;
    }
    @Transactional
    public void closeRoom(){
        List<Room> roomList=roomRepository.findAllByEndDate(LocalDate.now(clock).minusDays(1));
        for(Room room: roomList){
            room.settling();
        }
    }
    @Transactional
    public void settleRoom(Long id){
        List<TemporateResultResponse> resultArray=new ArrayList<>();
        Room room=roomRepository.findById(id).orElseThrow(()-> new BusinessException(ErrorCode.ROOM_NOT_FOUND));
        Set<Long> excludedList=room.getExcludedCategoryIds();
        List<Participation> participationList=participationRepository.findByRoomId(room.getId());
        for(Participation participation:participationList){
            if(participation.getRankingExcluded()){
                TemporateResultResponse resGiveup=new TemporateResultResponse(participation,null,null,null,null,false,"챌린지를 포기하였습니다.");
                resultArray.add(resGiveup);
                continue;
            }
            ExpenseSummary summary=participationRepository.summarize(participation,excludedList);
            int amount= summary.usedAmount();
            int savedAmount=room.getBudgetLimit()-amount;
            int excludedAmount= summary.excludedAmount();
            if(savedAmount<0){
                participation.setRankingExcluded(true);
                TemporateResultResponse resMinus=new TemporateResultResponse(participation,id,amount,excludedAmount,savedAmount,false,"상한선을 초과하였습니다.");
                resultArray.add(resMinus);
                continue;
            }
            TemporateResultResponse resMinus=new TemporateResultResponse(participation,id,amount,excludedAmount,savedAmount,true,null);
            resultArray.add(resMinus);
        }

        resultArray.sort(Comparator.comparing(
                TemporateResultResponse::savedAmount,
                Comparator.nullsLast(Comparator.reverseOrder())
        ));
        //구현 예정(challengeResult에 추가 예정)
    }

}
