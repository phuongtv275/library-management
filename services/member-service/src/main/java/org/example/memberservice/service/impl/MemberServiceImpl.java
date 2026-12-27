package org.example.memberservice.service.impl;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.memberservice.dto.CreateMemberRequest;
import org.example.memberservice.dto.MemberEligibilityResponse;
import org.example.memberservice.dto.MemberResponse;
import org.example.memberservice.entity.CardStatus;
import org.example.memberservice.entity.Member;
import org.example.memberservice.repository.MemberRepository;
import org.example.memberservice.service.MemberService;
import org.example.observability.exception.LibraryErrorCode;
import org.example.observability.exception.LibraryException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class MemberServiceImpl implements MemberService {

    private static final int DEFAULT_MAX_ACTIVE_LOANS = 5;

    private final MemberRepository memberRepository;
    private final Clock clock;

    @Override
    @Transactional
    public MemberResponse createMember(CreateMemberRequest request) {
        String memberCode = request.memberCode().trim();
        String email = request.email().trim().toLowerCase();

        if (memberRepository.existsByMemberCodeIgnoreCase(memberCode)) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Member with code " + memberCode + " already exists."
            );
        }
        if (memberRepository.existsByEmailIgnoreCase(email)) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Member with email " + email + " already exists."
            );
        }

        int maxLoans = request.maxActiveLoans() != null ? request.maxActiveLoans() : DEFAULT_MAX_ACTIVE_LOANS;
        Member member = Member.builder()
                .id(UUID.randomUUID())
                .memberCode(memberCode)
                .fullName(request.fullName().trim())
                .email(email)
                .cardStatus(CardStatus.ACTIVE)
                .maxActiveLoans(maxLoans)
                .createdAt(Instant.now(clock))
                .build();

        try {
            Member saved = memberRepository.saveAndFlush(member);
            log.info("Created member id={} memberCode={}", saved.getId(), saved.getMemberCode());
            return MemberResponse.from(saved);
        } catch (DataIntegrityViolationException ex) {
            throw new LibraryException(
                    LibraryErrorCode.DUPLICATE_RESOURCE,
                    "Member with code " + memberCode + " or email " + email + " already exists.",
                    ex
            );
        }
    }

    @Override
    @Transactional
    public MemberResponse updateStatus(UUID memberId, CardStatus newStatus) {
        Member member = findMemberOrThrow(memberId);
        member.setCardStatus(newStatus);
        Member saved = memberRepository.saveAndFlush(member);
        log.info("Updated member id={} cardStatus={}", saved.getId(), saved.getCardStatus());
        return MemberResponse.from(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public MemberEligibilityResponse getEligibility(UUID memberId) {
        Member member = findMemberOrThrow(memberId);
        boolean eligible = member.getCardStatus() == CardStatus.ACTIVE;
        log.info("Checked member eligibility id={} eligible={} status={}",
                member.getId(), eligible, member.getCardStatus());
        return new MemberEligibilityResponse(
                member.getId(),
                eligible,
                member.getCardStatus(),
                member.getMaxActiveLoans()
        );
    }

    private Member findMemberOrThrow(UUID memberId) {
        return memberRepository.findById(memberId)
                .orElseThrow(() -> new LibraryException(
                        LibraryErrorCode.RESOURCE_NOT_FOUND,
                        "Member " + memberId + " was not found."
                ));
    }
}
