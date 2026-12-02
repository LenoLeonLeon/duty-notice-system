package com.example.duty.repo;

import com.example.duty.entity.AttendRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface AttendRecordRepository extends JpaRepository<AttendRecord, Long> {

    List<AttendRecord> findByOrgIdOrderByStartDateAscIdAsc(Long orgId);

    Optional<AttendRecord> findByIdAndOrgId(Long id, Long orgId);
}
