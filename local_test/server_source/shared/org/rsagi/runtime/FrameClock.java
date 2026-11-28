package org.rsagi.runtime;

import java.util.*;
import org.rsagi.expedition.core.RoundCoordinator;

/** Simulation permits, not wall-clock time. Only a completed native tick consumes a permit. */
public final class FrameClock {
    public enum Phase { COLLECTING, STEPPING, FINISHED, ABORTED, STOPPING }
    private final RoundCoordinator rounds;
    private Phase phase=Phase.COLLECTING;
    private int remaining;
    private boolean frameOpen;
    private String fault="";
    private RoundCoordinator.RoundSnapshot batch;

    public FrameClock(Collection<String> teams,long seed){
        rounds=new RoundCoordinator(16,seed);
        new TreeSet<>(teams).forEach(rounds::registerTeam);rounds.start();
    }
    public void reserve(String team,long round,int credits){collecting();rounds.reserve(team,round,credits);}
    public void ready(String team,long round){collecting();rounds.ready(team,round);}
    public void waitForCredit(String team,long round){reserve(team,round,0);ready(team,round);}
    public RoundCoordinator.RoundSnapshot advance(){
        collecting();batch=rounds.beginStep();remaining=5;phase=Phase.STEPPING;return batch;
    }
    public boolean beginFrame(){
        if(phase!=Phase.STEPPING)return false;
        if(frameOpen||remaining<1)throw new IllegalStateException("FRAME_ALREADY_OPEN");
        frameOpen=true;return true;
    }
    public void completeFrame(){
        if(phase!=Phase.STEPPING||!frameOpen)throw new IllegalStateException("NO_FRAME_IN_PROGRESS");
        frameOpen=false;
        if(--remaining==0){rounds.completeStep(batch.roundId());phase=Phase.COLLECTING;}
    }
    public void abort(String reason){if(phase!=Phase.STOPPING&&phase!=Phase.FINISHED){phase=Phase.ABORTED;fault=reason;frameOpen=false;}}
    public void stop(){phase=Phase.STOPPING;frameOpen=false;}
    public void finish(){collecting();phase=Phase.FINISHED;frameOpen=false;}
    private void collecting(){if(phase!=Phase.COLLECTING)throw new IllegalStateException("NOT_COLLECTING: "+phase);}
    public Phase phase(){return phase;}
    public int remaining(){return remaining;}
    public long round(){return rounds.roundId();}
    public long logicalTicks(){return rounds.logicalTick();}
    public Map<String,Integer> credits(){return rounds.credits();}
    public Map<String,Integer> reservations(){return rounds.reservations();}
    public Set<String> ready(){return rounds.decisions().keySet();}
    public String commitment(){return rounds.seedCommitment();}
    public String fault(){return fault;}
}
