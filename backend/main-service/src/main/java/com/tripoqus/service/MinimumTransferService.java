package com.tripoqus.service;

import com.tripoqus.dto.response.MinimumTransferResponse;

import java.util.UUID;

public interface MinimumTransferService {

    MinimumTransferResponse getMinimumTransfers(UUID actorUserId, UUID groupId);
}