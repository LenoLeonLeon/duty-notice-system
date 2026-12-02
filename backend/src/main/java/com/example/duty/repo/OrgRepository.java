package com.example.duty.repo;

import com.example.duty.entity.Org;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface OrgRepository extends JpaRepository<Org, Long> {

    Optional<Org> findByName(String name);

    List<Org> findAllByOrderBySortNoAscIdAsc();
}
