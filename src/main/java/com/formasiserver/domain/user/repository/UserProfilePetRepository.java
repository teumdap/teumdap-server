package com.formasiserver.domain.user.repository;

import com.formasiserver.domain.user.entity.UserProfilePet;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface UserProfilePetRepository extends JpaRepository<UserProfilePet, Long> {

    List<UserProfilePet> findAllByUser_UserIdOrderById(UUID userId);

    @Modifying
    @Query("delete from UserProfilePet p where p.user.userId = :userId")
    void deleteByUserId(UUID userId);
}
