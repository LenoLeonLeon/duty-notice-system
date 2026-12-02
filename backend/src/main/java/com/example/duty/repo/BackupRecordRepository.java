package com.example.duty.repo;

import com.example.duty.entity.BackupRecord;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BackupRecordRepository extends JpaRepository<BackupRecord, Long> {

    List<BackupRecord> findAllByOrderByIdDesc();

    List<BackupRecord> findTop30ByOrderByIdDesc();
}
