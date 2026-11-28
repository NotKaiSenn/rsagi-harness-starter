package org.rsagi.expedition.core;
/** One effective draw distinguishes the ordinary and enhanced break outcomes. */
public final class EyePolicy {
    private EyePolicy(){}
    public record Decision(boolean dropItem,boolean enhancedBreak,int enhancedCount){}
    public static Decision decide(int throwIndex,int enhancedCount,double probability,double draw){
        if(throwIndex<1||throwIndex>4||enhancedCount<0||enhancedCount>2||!Double.isFinite(probability)||probability<.2||probability>.35
            ||!Double.isFinite(draw)||draw<0||draw>=1)throw new IllegalArgumentException("Invalid eye policy input");
        double threshold=enhancedCount<2?probability:.2;
        boolean broken=draw<threshold;
        boolean enhanced=broken&&draw>=.2;
        return new Decision(!broken,enhanced,enhancedCount+(enhanced?1:0));
    }
}
