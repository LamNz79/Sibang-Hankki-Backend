package com.sibang.hankki.user.adapter.out.persistence.repository;

import com.sibang.hankki.user.adapter.out.persistence.entity.UserEntity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserAuthenticationRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByUserid(String userid);

    boolean existsByUserid(String userid);

    boolean existsByEmailIgnoreCaseAndDeletedAtIsNull(String email);

    Optional<UserEntity> findByIdAndRoleAndStatusAndDeletedAtIsNull(UUID id, String role, String status);

    Optional<UserEntity> findByIdAndStatusAndDeletedAtIsNull(UUID id, String status);

    Optional<UserEntity> findByUseridAndStatusAndDeletedAtIsNull(String userid, String status);
}
