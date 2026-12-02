package com.example.duty.repo;

import com.example.duty.entity.PersonColumn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PersonColumnRepository extends JpaRepository<PersonColumn, Long> {

    List<PersonColumn> findAllByOrderBySortNoAscIdAsc();

    Optional<PersonColumn> findByColKey(String colKey);

    boolean existsByColKey(String colKey);

    boolean existsByColLabel(String colLabel);
}
