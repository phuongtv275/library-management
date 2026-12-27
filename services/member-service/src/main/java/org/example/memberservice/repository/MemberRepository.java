package org.example.memberservice.repository;

import org.example.memberservice.entity.Member;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface MemberRepository extends JpaRepository<Member, UUID> {

    boolean existsByMemberCodeIgnoreCase(String memberCode);

    boolean existsByEmailIgnoreCase(String email);
}
