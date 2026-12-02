package com.example.duty.repo;

import com.example.duty.entity.AttendPerson;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AttendPersonRepository extends JpaRepository<AttendPerson, Long> {

    List<AttendPerson> findByOrgIdAndDeletedOrderBySortNoAscIdAsc(Long orgId, Integer deleted);

    Optional<AttendPerson> findByIdAndOrgIdAndDeleted(Long id, Long orgId, Integer deleted);

    /** 同名去重（org 内，仅未删除的） */
    Optional<AttendPerson> findFirstByOrgIdAndNameAndDeleted(Long orgId, String name, Integer deleted);

    @Query("select coalesce(max(p.sortNo), 0) from AttendPerson p where p.orgId = :orgId")
    Integer maxSortNo(@Param("orgId") Long orgId);
}
