package com.dellivery.reschedule;

import java.time.Duration;
import java.util.function.Supplier;

final class TurnDeadline {
    private static final ThreadLocal<Long> UNTIL=new ThreadLocal<>();
    private TurnDeadline(){}
    static <T> T within(Duration limit,Supplier<T> work) {
        Long previous=UNTIL.get();
        UNTIL.set(System.nanoTime()+limit.toNanos());
        try{return work.get();}
        finally{if(previous==null)UNTIL.remove();else UNTIL.set(previous);}
    }
    static boolean permits(Duration needed) {
        Long until=UNTIL.get();
        return until==null||until-System.nanoTime()>needed.toNanos();
    }
}
