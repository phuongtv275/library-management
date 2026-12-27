package org.example.fineservice.service;

import org.example.fineservice.consumer.LoanReturnedEventPayload;
import org.example.fineservice.entity.Fine;

import java.util.Optional;

public interface FineService {

    Optional<Fine> processLoanReturned(LoanReturnedEventPayload event);
}
