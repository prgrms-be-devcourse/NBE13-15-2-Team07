package com.kdt.nbe13152team07.Participation;

import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomRepository;
import com.kdt.nbe13152team07.room.RoomStatus;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;

@Service
public class ParticipationService {
    private final ParticipationRepository participationRepository;
    private final Clock clock;
    private final UserRepository userRepository;
    private final RoomRepository roomRepository;


    @Autowired
    public ParticipationService(ParticipationRepository participationRepository, UserRepository userRepository, Clock clock, RoomRepository roomRepository){
        this.participationRepository=participationRepository;
        this.userRepository= userRepository;
        this.clock=clock;
        this.roomRepository = roomRepository;
    }
    //F14 포기
    @Transactional
    public ParticipationResponse giveUp(Long user_id){
        //방 id 찾기
        Long roomId=participationRepository.findRoomIdByActiveUserId(user_id).orElseThrow(()->new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));
        //room 찾기(비관적 락 걸기)
        Room room=roomRepository.findByIdForUpdate(roomId).orElseThrow(()->new BusinessException(ErrorCode.ROOM_NOT_FOUND));
        //roomStatus 찾기
        RoomStatus roomResult=room.getStatus();
        //participation 정보 찾기
        Participation ParticipationResult=participationRepository.findByActiveUserId(user_id).orElseThrow(()->new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));
        ParticipationStatus userStatus=ParticipationResult.getStatus();
        User user=ParticipationResult.getUser();

        if(roomResult.equals(RoomStatus.RECRUITING)&& userStatus.equals(ParticipationStatus.ACTIVE)){
           //방이 시작 전 상태일 때
            throw new BusinessException(ErrorCode.ROOM_NOT_STARTED);
        }
        else if(roomResult.equals(RoomStatus.IN_PROGRESS) && userStatus.equals(ParticipationStatus.ACTIVE)){
            //방이 시작했을 때 상태를 바꾼다.
            LocalDateTime now=LocalDateTime.now(clock);
            LocalDate rejoin=now.toLocalDate();
            ParticipationResult.setStatus(ParticipationStatus.GIVEN_UP);
            ParticipationResult.setGivenUpAt(now);
            ParticipationResult.setRankingExcluded(true);
            user.restrictRejoin(rejoin);
            user.minusPoint(20);// 포기시, 20점 차감
            userRepository.save(user);
            participationRepository.save(ParticipationResult);

            long count=participationRepository.countByRoomIdAndStatus(room.getId(),ParticipationStatus.ACTIVE);
           if(count==1){
               Participation leftPerson=participationRepository.findByRoomIdAndStatus(room.getId(),ParticipationStatus.ACTIVE).getFirst();
               leftPerson.setStatus(ParticipationStatus.ROOM_CANCELED);
               room.delete();
           }else if(count==0){
               room.delete();
           }
            return toResponse(ParticipationResult, user.getRejoinableFrom());   // 재참여 가능일 = 내일

        }
        else{
            //그 이외의 상황들은 모두 모집중이 아닌 상태로 에러
            throw new BusinessException(ErrorCode.ROOM_NOT_RECRUITING);
        }
    }
    // 진행 중인 방에 참여 중이면 순위 제외 표시 (통장 연결 해제 시 PaymentLinkService 가 호출)
    @Transactional
    public void markRankingExcludedIfInProgress(Long userId){
        participationRepository.findByActiveUserId(userId)
                .filter(p -> p.getRoom().getStatus() == RoomStatus.IN_PROGRESS)
                .ifPresent(p -> p.setRankingExcluded(true));
    }

    @Transactional(readOnly = true)
    public DashBoardResponse dashBoardResponse(Long userId){
        //participation 찾기
       Participation participation=participationRepository.findByActiveUserId(userId).orElseThrow(()->new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));
       Room room=participation.getRoom();
       //방의 상태 처리
       if(!room.getStatus().equals(RoomStatus.IN_PROGRESS)){
          throw new BusinessException(ErrorCode.ROOM_NOT_PROGRESS);
       }
       int limitAmount=room.getBudgetLimit();
       ExpenseSummary summary=participationRepository.summarize(participation,room.getExcludedCategoryIds());
       int amount=limitAmount-summary.usedAmount();
       LocalDate startDate=room.getStartDate();
       LocalDate endDate=room.getEndDate();
       long leftDays= ChronoUnit.DAYS.between(LocalDate.now(clock),endDate)+1;
       long recommendAmount=0L;
       if(leftDays!=0 && amount>=0){
           recommendAmount=amount/leftDays;
       }
       return new DashBoardResponse(room.getId(),limitAmount,summary.usedAmount(),summary.excludedAmount(),amount,startDate,endDate,leftDays,recommendAmount);

    }
    private ParticipationResponse toResponse(Participation participation,LocalDate date){
        return new ParticipationResponse(participation.getId(),participation.getRoom().getId(),participation.getStatus(),participation.getJoinedAt().atZone(clock.getZone()).toOffsetDateTime(),participation.getGivenUpAt().atZone(clock.getZone()).toOffsetDateTime(),date);
    }



}
