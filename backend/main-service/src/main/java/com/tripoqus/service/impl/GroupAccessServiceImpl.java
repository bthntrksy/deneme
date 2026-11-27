package com.tripoqus.service.impl;

import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.service.GroupAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class GroupAccessServiceImpl implements GroupAccessService {

    private final GroupMemberRepository groupMemberRepository;

    public GroupAccessServiceImpl(GroupMemberRepository groupMemberRepository) {
        this.groupMemberRepository = groupMemberRepository;
    }

    @Override
    public void requireActiveMember(UUID groupId, UUID userId) {
        if (!isActiveMember(groupId, userId)) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Access denied: user is not an active member of this group"
            );
        }
    }

    @Override
    public void requireAdmin(UUID groupId, UUID userId) {
        if (groupId == null || userId == null) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Access denied: group admin privileges are required"
            );
        }

        boolean isAdmin = groupMemberRepository.existsActiveMembershipWithRole(
            groupId,
            userId,
            GroupMemberRole.GROUP_ADMIN,
            GroupMemberStatus.ACTIVE
        );

        if (!isAdmin) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Access denied: group admin privileges are required"
            );
        }
    }

    @Override
    public boolean isActiveMember(UUID groupId, UUID userId) {
        if (groupId == null || userId == null) {
            return false;
        }

        return groupMemberRepository.existsActiveMembership(
            groupId,
            userId,
            GroupMemberStatus.ACTIVE
        );
    }
}