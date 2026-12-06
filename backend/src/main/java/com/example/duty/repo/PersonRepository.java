package com.example.duty.repo;

import com.example.duty.entity.Person;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PersonRepository extends JpaRepository<Person, Long> {

    /** 未删除的整表（按组织 + 行序）；调用方按 scope 再筛，量级为分队名册（百级） */
    List<Person> findByDeletedOrderBySortNoAscIdAsc(Boolean deleted);

    Optional<Person> findByIdAndDeleted(Long id, Boolean deleted);

    /** 单位内查重：同一证件号在「未删除」范围内唯一 */
    Optional<Person> findByOrgIdAndIdCardAndDeleted(Long orgId, String idCard, Boolean deleted);

    /** 末尾追加用：某单位当前最大行序，没有行时返回 0 */
    @Query("select coalesce(max(p.sortNo), 0) from Person p where p.orgId = :orgId and p.deleted = false")
    Integer maxSortNo(@Param("orgId") Long orgId);

    @Query("select coalesce(max(p.sortNo), 0) from Person p where p.deleted = false")
    Integer maxSortNoAll();
}
