package com.tripoqus.service;

import com.tripoqus.dto.request.CreateGroupRequest;
import com.tripoqus.dto.response.GroupResponse;

import java.util.List;
import java.util.UUID;

public interface GroupService {

    GroupResponse createGroup(UUID actorUserId, CreateGroupRequest request);

    List<GroupResponse> getUserGroups(UUID actorUserId);

    GroupResponse getGroupDetail(UUID actorUserId, UUID groupId);
}