package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Participation.Participation;

public record TemporateResultResponse (
      Participation participation,
      Long roomId,
      Integer  usedAmount,
      Integer excludedAmount,
      Integer savedAmount,
      Boolean success,
      String excludedReason

){
}
