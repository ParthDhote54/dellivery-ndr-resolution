package com.dellivery.reschedule;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

final class WorkerLoop implements AutoCloseable {
    private final ScheduledExecutorService executor=Executors.newSingleThreadScheduledExecutor(r->{
        Thread worker=new Thread(r,"dellivery-controlled-worker");worker.setDaemon(true);return worker;
    });
    WorkerLoop(ReminderWork work) {
        executor.scheduleWithFixedDelay(()->{
            try{work.tick();}
            catch(RuntimeException deferred){
                // The DB remains authoritative; a failed tick leaves pending work visible for the next bounded attempt.
                System.getLogger(WorkerLoop.class.getName()).log(System.Logger.Level.WARNING,"Controlled worker deferred");
            }
        },1,5,TimeUnit.SECONDS);
    }
    @Override public void close(){
        executor.shutdownNow();
        try{if(!executor.awaitTermination(15,TimeUnit.SECONDS))throw new IllegalStateException("Controlled worker still active");}
        catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
    }
}
