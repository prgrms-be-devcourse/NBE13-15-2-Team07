package com.kdt.nbe13152team07.ChallengeResult;

import com.kdt.nbe13152team07.Participation.Participation;

public record TemporateResultResponse (
      Participation participation,
      int used,
      int excluded,
      int saved,
      ExcludedReason excludedReason

){
}
