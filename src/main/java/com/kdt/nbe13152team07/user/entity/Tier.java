package com.kdt.nbe13152team07.user.entity;

public enum Tier {
    BRONZE(0), SILVER(30), GOLD(90),PLATINUM(150);
    private final int minValue;
    Tier(int value){
        this.minValue=value;
    }
    public static Tier from(int score){
        Tier result=Tier.BRONZE;
        for(Tier t: values()){
            if(score>=t.minValue) result=t;
        }
        return result;
    }
}
