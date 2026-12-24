package com.tripoqus.repository;

import com.tripoqus.entity.UserPreferenceTag;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface UserPreferenceTagRepository extends JpaRepository<UserPreferenceTag, UUID> {

    List<UserPreferenceTag> findAllByGroupMemberId(UUID groupMemberId);

    List<UserPreferenceTag> findAllByGroupMemberIdIn(Collection<UUID> groupMemberIds);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM UserPreferenceTag t WHERE t.groupMember.id = :groupMemberId")
    void deleteAllByGroupMemberId(@Param("groupMemberId") UUID groupMemberId);
}