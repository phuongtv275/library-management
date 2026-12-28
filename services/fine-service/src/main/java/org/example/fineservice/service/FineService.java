package org.example.fineservice.service;

import org.example.fineservice.consumer.LoanReturnedEventPayload;
import org.example.fineservice.dto.FineResponse;
import org.example.fineservice.entity.Fine;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FineService {

    Optional<Fine> processLoanReturned(LoanReturnedEventPayload event);

    List<FineResponse> getFinesByMember(UUID memberId);

    FineResponse payFine(UUID fineId);
}
