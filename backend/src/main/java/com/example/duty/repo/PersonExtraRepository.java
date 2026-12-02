package com.example.duty.repo;

import com.example.duty.entity.PersonExtra;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PersonExtraRepository extends JpaRepository<PersonExtra, Long> {

    List<PersonExtra> findByPersonIdIn(List<Long> personIds);

    List<PersonExtra> findByPersonId(Long personId);

    Optional<PersonExtra> findByPersonIdAndColKey(Long personId, String colKey);

    void deleteByPersonId(Long personId);

    void deleteByColKey(String colKey);
}
