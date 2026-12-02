package com.example.duty.repo;

import com.example.duty.entity.DutyStat;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface DutyStatRepository extends JpaRepository<DutyStat, Long> {

    /** 列表默认口径：新录入的排前面 */
    List<DutyStat> findAllByOrderByIdDesc();
}
