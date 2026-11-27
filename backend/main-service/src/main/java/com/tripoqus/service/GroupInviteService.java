package com.tripoqus.service;

import com.tripoqus.dto.request.CreateInviteRequest;
import com.tripoqus.dto.request.JoinGroupRequest;
import com.tripoqus.dto.response.GroupInviteResponse;
import com.tripoqus.dto.response.GroupMemberResponse;

import java.util.UUID;

public interface GroupInviteService {

    GroupInviteResponse createInvite(UUID actorUserId, UUID groupId, CreateInviteRequest request);

    void revokeInvite(UUID actorUserId, UUID groupId, String inviteCode);

    GroupMemberResponse joinGroup(UUID actorUserId, JoinGroupRequest request);
}