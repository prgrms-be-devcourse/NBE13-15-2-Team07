package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Participation.ExpenseSummary;
import com.kdt.nbe13152team07.Participation.Participation;
import com.kdt.nbe13152team07.Participation.ParticipationStatus;
import com.kdt.nbe13152team07.global.common.PageResponse;
import com.kdt.nbe13152team07.global.common.SliceResponse;
import com.kdt.nbe13152team07.global.error.BusinessException;
import com.kdt.nbe13152team07.global.error.ErrorCode;
import com.kdt.nbe13152team07.payment.service.PaymentLinkService;
import com.kdt.nbe13152team07.room.ParticipationRepository;
import com.kdt.nbe13152team07.room.Room;
import com.kdt.nbe13152team07.room.RoomRepository;
import com.kdt.nbe13152team07.room.RoomStatus;
import com.kdt.nbe13152team07.user.entity.User;
import com.kdt.nbe13152team07.user.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class ResultService {
private final RoomRepository roomRepository;
private final ParticipationRepository participationRepository;
private final ChallengeResultRepository challengeResultRepository;
private final RoomResultStatsRepository roomResultStatsRepository;
private final PaymentLinkService paymentLinkService;
private final Clock clock;
    @Autowired
    public ResultService(RoomRepository roomRepository, ParticipationRepository participationRepository, ChallengeResultRepository challengeResultRepository, RoomResultStatsRepository roomResultStatsRepository, PaymentLinkService paymentLinkService, Clock clock) {
        this.roomRepository = roomRepository;
        this.participationRepository = participationRepository;
        this.challengeResultRepository = challengeResultRepository;

        this.roomResultStatsRepository = roomResultStatsRepository;
        this.paymentLinkService = paymentLinkService;
        this.clock = clock;
    }

    @Transactional
    public void closeRoom(){
        List<Room> roomList=roomRepository.findAllByEndDateLessThanEqualAndStatus(LocalDate.now(clock).minusDays(1), RoomStatus.IN_PROGRESS);
        for(Room room: roomList){
            room.settling();
        }
    }
    @Transactional
    public void settleRoom(Long roomId){
      Room room=roomRepository.findByIdForUpdate(roomId).orElseThrow(()->new BusinessException(ErrorCode.ROOM_NOT_FOUND));
      if(room.getStatus()!=RoomStatus.SETTLING){
          return;
      }
      Set<Long> excludedIds=room.getExcludedCategoryIds();
      Collection<Long> idsForQuery=excludedIds.isEmpty() ? Set.of(-1L): excludedIds;
        OffsetDateTime now=OffsetDateTime.now(clock);

        List<TemporateResultResponse> rankable=new ArrayList<>();
        List<TemporateResultResponse> unranked=new ArrayList<>();
        for(Participation p: participationRepository.findByRoomId(roomId)){
            //방의 참여자 쓴 비용, 제외된 비용 도출
            ExpenseSummary summary=participationRepository.summarize(p,idsForQuery);
            int used= summary.usedAmount();
            int excluded=summary.excludedAmount();
            int saved=room.getBudgetLimit()-used;
            //제외된 원인
            ExcludedReason reason=decideReason(p,saved);
            //일시적인 결과 값 생성, 랭킹 제외 여부 판별 후 분류
            TemporateResultResponse calc=new TemporateResultResponse(p,used,excluded,saved,reason);
            if(reason==null){
                rankable.add(calc);
            }else{
                unranked.add(calc);
            }
        }
        //정렬(동점이면 id순으로 배열)
        rankable.sort(Comparator.comparingInt(TemporateResultResponse::saved).reversed().thenComparing(c->c.participation().getId()));
        List<ChallengeResult> results=new ArrayList<>();
        int rank=0;
        for(int i=0;i<rankable.size();i++){
            TemporateResultResponse tem=rankable.get(i);
            if(i==0 || tem.saved()!=rankable.get(i-1).saved()){
                rank=i+1;
            }
            User user=tem.participation().getUser();
            if(user.getDeletedAt()==null) {
                int score = 20 * (rankable.size() - rank + 1) / rankable.size();//스코어 계산
                tem.participation().getUser().plusPoint(score);
            }
            results.add(ChallengeResult.ranked(tem.participation(),tem.used(),tem.excluded(),tem.saved(),rank,now));
        }
        for(TemporateResultResponse tem: unranked){
            results.add(ChallengeResult.excluded(tem.participation(),tem.used(),tem.excluded(),tem.saved(),tem.excludedReason(),now));
        }
        //저장
        challengeResultRepository.saveAll(results);
        //방 통계 저장
        roomResultStatsRepository.save(buildStats(roomId,rankable,now));
        //상태 정리(participation상태 COMPLETED로 바꿈)
        for (Participation p : participationRepository.findByRoomIdAndStatus(roomId, ParticipationStatus.ACTIVE)) {
            p.setStatus(ParticipationStatus.COMPLETED);
        }
        //방의 상태 바꿈(Settled)
        room.settled();

    }
    //userid로 모든 결과 조회하기
    @Transactional(readOnly = true)
    public SliceResponse<MyResultSummary>findMyResults(Long userId,int page,int size){
        Slice<MyResultSummary> result=challengeResultRepository.findAllByUserId(userId,PageRequest.of(page,Math.min(size,100)))
                .map(MyResultSummary::fromChallenge);
        return SliceResponse.from(result);
    }
    //roomId,userId로 결과 찾기
    @Transactional(readOnly = true)
    public ResultResponse getMyResult(Long roomId,Long userId){
        Room room= roomRepository.findById(roomId).orElseThrow(()-> new BusinessException(ErrorCode.ROOM_NOT_FOUND));
        if(room.getStatus()!=RoomStatus.SETTLED){
            throw new BusinessException(ErrorCode.NOT_SETTLED_YET);
        }
        ChallengeResult my=challengeResultRepository.findMyResult(roomId,userId).orElseThrow(()->new BusinessException(ErrorCode.NOT_ROOM_MEMBER));
        RoomResultStats stats=roomResultStatsRepository.findById(roomId).orElseThrow(()-> new BusinessException(ErrorCode.NOT_SETTLED_YET));
        return new ResultResponse(roomId,room.getBudgetLimit(),my.getUsedAmount(),my.getSavedAmount(),my.isRanked(),my.getRankNo(),stats.getRankedCount(),my.getExcludedReason(),new ResultResponse.Group(stats.getMaxUsed(),stats.getMinUsed(),stats.getAverageUsed(),stats.getMedianUsed()));
    }
    //S1 결과 조회(participationId로 조회)
    @Transactional(readOnly = true)
    public ResultResponse getMyResultByParticipation(Long participationId,Long userId){
        Participation participation=participationRepository.findById(participationId).orElseThrow(()->new BusinessException(ErrorCode.PARTICIPATION_NOT_FOUND));
        //본인 기록인지 확인
        if(!participation.getUser().getId().equals(userId)){
            throw new BusinessException(ErrorCode.FORBIDDEN);
        }
        return getMyResult(participation.getRoom().getId(),userId);
    }

    //S2 간략한 랭킹 조회(pageable)
    @Transactional(readOnly = true)
    public PageResponse<RankingEntry> getRanking(Long roomId,Long userId,int page,int size){
        Room room=roomRepository.findById(roomId).orElseThrow(()->new BusinessException(ErrorCode.ROOM_NOT_FOUND));
        if(!participationRepository.existsByRoomIdAndUserId(roomId,userId)){
            throw new BusinessException(ErrorCode.NOT_ROOM_MEMBER);
        }
        if(room.getStatus()!=RoomStatus.SETTLED){
            throw new BusinessException(ErrorCode.NOT_SETTLED_YET);
        }
        Page<RankingEntry>result=challengeResultRepository.findRanking(roomId, PageRequest.of(page,Math.min(size,100)))
                .map(r-> {
                    User user=r.getParticipation().getUser();
                    String nickname=(user.getDeletedAt()!=null) ? "탈퇴한 사용자" :user.getNickname();
                    return new RankingEntry(
                        r.getRankNo(),
                        nickname,
                        r.getSavedAmount(),
                        user.getId().equals(userId));
                        }
                );
        return PageResponse.from(result);
    }
    private ExcludedReason decideReason(Participation p,int saved){
        if(p.getStatus()==ParticipationStatus.GIVEN_UP){
            return ExcludedReason.GAVE_UP;
        }
        // 진행 중에 연결을 해제했다가 다시 연결한 경우도 제외 (해제 순간 ranking_excluded 가 켜짐)
        if(Boolean.TRUE.equals(p.getRankingExcluded()) || !paymentLinkService.isLinked(p.getUser().getId())){
            return ExcludedReason.UNLINKED;
        }
        if(saved<0){
            return ExcludedReason.OVER_BUDGET;
        }
        return null;
    }
    //방 정보 생성
    private RoomResultStats buildStats(Long roomId,List<TemporateResultResponse> rankable,OffsetDateTime now){
        if(rankable.isEmpty()){
            return RoomResultStats.empty(roomId,now);
        }
        List<Integer> used=rankable.stream()
                .map(TemporateResultResponse::used)
                .sorted()
                .toList();
        int n=used.size();

        int min=used.get(0);
        int max=used.get(n-1);
        int average=(int)(used.stream().mapToLong(Integer::intValue).sum()/n);
        int median=(n%2==1) ? used.get(n/2) : (used.get(n/2-1)+used.get(n/2))/2;
        return RoomResultStats.of(roomId,n,max,min,average,median,now);
    }

}
