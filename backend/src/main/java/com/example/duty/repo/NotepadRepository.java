package com.example.duty.repo;

import com.example.duty.entity.Notepad;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface NotepadRepository extends JpaRepository<Notepad, Long> {

    /** 按账号查唯一那条记事 */
    Optional<Notepad> findByUserId(Long userId);

    boolean existsByUserId(Long userId);

    /**
     * 原子 upsert：靠 user_id 唯一索引 + ON DUPLICATE KEY UPDATE。
     * 并发首写也只有一条，不会撞唯一索引报错。
     */
    @Modifying
    @Query(value = "INSERT INTO notepad (user_id, content, updated_at) VALUES (:userId, :content, :now) "
            + "ON DUPLICATE KEY UPDATE content = VALUES(content), updated_at = VALUES(updated_at)",
            nativeQuery = true)
    int upsert(@Param("userId") Long userId,
               @Param("content") String content,
               @Param("now") LocalDateTime now);
}
