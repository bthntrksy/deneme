package com.tripoqus.service.impl;

import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.GroupInvite;
import com.tripoqus.entity.GroupMember;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.GroupMemberRole;
import com.tripoqus.entity.enums.GroupMemberStatus;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.GroupInviteRepository;
import com.tripoqus.repository.GroupMemberRepository;
import com.tripoqus.repository.GroupRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.GroupAccessService;
import com.tripoqus.service.GroupInviteService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
public class GroupInviteServiceImpl implements GroupInviteService {

    private static final int DEFAULT_TTL_HOURS = 48;
    private static final int DEFAULT_MAX_USES = 15;
    private static final int INVITE_CODE_LENGTH = 16;
    private static final String INVITE_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    private final SecureRandom secureRandom = new SecureRandom();

    private final GroupInviteRepository groupInviteRepository;
    private final GroupRepository groupRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final UserRepository userRepository;
    private final GroupAccessService groupAccessService;

    public GroupInviteServiceImpl(
        GroupInviteRepository groupInviteRepository,
        GroupRepository groupRepository,
        GroupMemberRepository groupMemberRepository,
        UserRepository userRepository,
        GroupAccessService groupAccessService
    ) {
        this.groupInviteRepository = groupInviteRepository;
        this.groupRepository = groupRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.userRepository = userRepository;
        this.groupAccessService = groupAccessService;
    }

    @Override
    @Transactional
    public GroupInviteResponse createInvite(UUID actorUserId, UUID groupId, CreateInviteRequest request) {
        if (actorUserId == null || groupId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and group ID are required");
        }

        groupAccessService.requireAdmin(groupId, actorUserId);

        int ttlHours = (request != null && request.ttlHours() != null)
            ? request.ttlHours()
            : DEFAULT_TTL_HOURS;
        int maxUses = (request != null && request.maxUses() != null)
            ? request.maxUses()
            : DEFAULT_MAX_USES;

        if (ttlHours < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "TTL hours must be at least 1");
        }
        if (maxUses < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Max uses must be at least 1");
        }

        Group group = groupRepository.findActiveById(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        User creator = userRepository.findActiveById(actorUserId, UserStatus.ACTIVE)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Active user not found"));

        GroupInvite invite = new GroupInvite();
        invite.setGroup(group);
        invite.setInviteCode(generateUniqueInviteCode());
        invite.setCreatedBy(creator);
        invite.setMaxUses(maxUses);
        invite.setUsedCount(0);
        invite.setExpiresAt(OffsetDateTime.now().plusHours(ttlHours));
        invite.setIsRevoked(false);
        invite.setRevokedAt(null);

        GroupInvite savedInvite = groupInviteRepository.save(invite);
        return toGroupInviteResponse(savedInvite);
    }

    @Override
    @Transactional
    public void revokeInvite(UUID actorUserId, UUID groupId, String inviteCode) {
        if (actorUserId == null || groupId == null || inviteCode == null || inviteCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID, group ID and invite code are required");
        }

        groupAccessService.requireAdmin(groupId, actorUserId);

        groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        GroupInvite invite = groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, inviteCode.trim())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invite code not found"));

        if (!Boolean.TRUE.equals(invite.getIsRevoked())) {
            invite.setIsRevoked(true);
            invite.setRevokedAt(OffsetDateTime.now());
            groupInviteRepository.save(invite);
        }
    }

    @Override
    @Transactional
    public GroupMemberResponse joinGroup(UUID actorUserId, JoinGroupRequest request) {
        if (actorUserId == null || request == null || request.inviteCode() == null || request.inviteCode().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Actor user ID and invite code are required");
        }

        String normalizedCode = request.inviteCode().trim();

        User user = userRepository.findActiveById(actorUserId, UserStatus.ACTIVE)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Active user not found"));

        UUID groupId = groupInviteRepository.findGroupIdByInviteCode(normalizedCode)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invalid invite code"));

        Group group = groupRepository.findActiveByIdForUpdate(groupId)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Group not found"));

        GroupInvite invite = groupInviteRepository.findByGroupIdAndInviteCodeForUpdate(groupId, normalizedCode)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invalid invite code"));

        if (Boolean.TRUE.equals(invite.getIsRevoked())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite code has been revoked");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (!invite.getExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite code has expired");
        }

        if (invite.getUsedCount() >= invite.getMaxUses()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invite code has reached its maximum uses");
        }

        Optional<GroupMember> existingMemberOpt = groupMemberRepository.findByGroupIdAndUserId(groupId, actorUserId);
        if (existingMemberOpt.isPresent() && existingMemberOpt.get().getStatus() == GroupMemberStatus.ACTIVE) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "User is already an active member of this group");
        }

        long activeMemberCount = groupMemberRepository.countByGroupIdAndStatus(groupId, GroupMemberStatus.ACTIVE);
        if (activeMemberCount >= group.getMaxMembers()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Group has reached maximum member capacity");
        }

        GroupMember member;
        if (existingMemberOpt.isPresent()) {
            member = existingMemberOpt.get();
            member.setRole(GroupMemberRole.MEMBER);
            member.setStatus(GroupMemberStatus.ACTIVE);
            member.setLeftAt(null);
            member.setJoinedAt(now);
        } else {
            member = new GroupMember();
            member.setGroup(group);
            member.setUser(user);
            member.setRole(GroupMemberRole.MEMBER);
            member.setStatus(GroupMemberStatus.ACTIVE);
            member.setJoinedAt(now);
        }

        GroupMember savedMember = groupMemberRepository.save(member);

        invite.setUsedCount(invite.getUsedCount() + 1);
        groupInviteRepository.save(invite);

        return new GroupMemberResponse(
            savedMember.getId(),
            user.getId(),
            user.getFullName(),
            user.getAvatarUrl(),
            savedMember.getRole(),
            savedMember.getStatus(),
            savedMember.getJoinedAt()
        );
    }

    private String generateUniqueInviteCode() {
        String code;
        do {
            StringBuilder sb = new StringBuilder(INVITE_CODE_LENGTH);
            for (int i = 0; i < INVITE_CODE_LENGTH; i++) {
                int index = secureRandom.nextInt(INVITE_CODE_ALPHABET.length());
                sb.append(INVITE_CODE_ALPHABET.charAt(index));
            }
            code = sb.toString();
        } while (groupInviteRepository.existsByInviteCode(code));
        return code;
    }

    private GroupInviteResponse toGroupInviteResponse(GroupInvite invite) {
        return new GroupInviteResponse(
            invite.getId(),
            invite.getGroup().getId(),
            invite.getInviteCode(),
            invite.getCreatedBy().getId(),
            invite.getMaxUses(),
            invite.getUsedCount(),
            invite.getExpiresAt(),
            invite.getIsRevoked(),
            invite.getRevokedAt(),
            invite.getCreatedAt()
        );
    }
}