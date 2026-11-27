package com.tripoqus.service;

import java.util.UUID;

public interface GroupAccessService {

    void requireActiveMember(UUID groupId, UUID userId);

    void requireAdmin(UUID groupId, UUID userId);

    boolean isActiveMember(UUID groupId, UUID userId);
}