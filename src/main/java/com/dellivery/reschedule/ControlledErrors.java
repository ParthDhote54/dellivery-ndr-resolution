package com.dellivery.reschedule;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages="com.dellivery.reschedule")
class ControlledErrors {
    @ExceptionHandler(Reschedule.Missing.class)
    ResponseEntity<Void> missing(){return ResponseEntity.notFound().build();}
    @ExceptionHandler(Reschedule.Conflict.class)
    ResponseEntity<Void> conflict(){return ResponseEntity.status(409).build();}
    @ExceptionHandler({PostgresBudget.Busy.class,TmsPort.Failure.class})
    ResponseEntity<Void> deferred(){return ResponseEntity.status(503).build();}
}
