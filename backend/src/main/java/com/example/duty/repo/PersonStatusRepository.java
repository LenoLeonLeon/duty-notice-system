package com.example.duty.repo;

import com.example.duty.entity.PersonStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PersonStatusRepository extends JpaRepository<PersonStatus, Long> {

    /** 契约 §38.4 的排序：fill_time desc（最新填报在最上），id desc 兜底保证稳定 */
    List<PersonStatus> findAllByOrderByFillTimeDescIdDesc();

    List<PersonStatus> findByOrgIdOrderByFillTimeDescIdDesc(Long orgId);

    List<PersonStatus> findByOrgIdInOrderByFillTimeDescIdDesc(List<Long> orgIds);

    Optional<PersonStatus> findByIdAndOrgId(Long id, Long orgId);

    /** 按姓名导入时取该人员的最新一条记录（有则 update，无则 insert） */
    Optional<PersonStatus> findFirstByPersonIdAndOrgIdOrderByFillTimeDescIdDesc(Long personId, Long orgId);

    /** §39：人员列表一次批量取状态，避免 N+1。 */
    List<PersonStatus> findByPersonIdInOrderByFillTimeDescIdDesc(Collection<Long> personIds);

    void deleteByPersonId(Long personId);
}
