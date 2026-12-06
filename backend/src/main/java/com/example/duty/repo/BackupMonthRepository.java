package com.example.duty.repo;

import com.example.duty.entity.BackupMonth;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 备份按月留存，主键为 period（yyyy-MM）。
 */
public interface BackupMonthRepository extends JpaRepository<BackupMonth, String> {
}
