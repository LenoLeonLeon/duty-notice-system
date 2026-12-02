package com.example.duty.repo;

import com.example.duty.entity.SysUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SysUserRepository extends JpaRepository<SysUser, Long> {

    Optional<SysUser> findByUsername(String username);

    List<SysUser> findAllByOrderByIdAsc();

    boolean existsByUsername(String username);
}
