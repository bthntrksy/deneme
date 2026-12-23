package com.tripoqus.service;

import java.util.Optional;
import java.util.UUID;

import com.tripoqus.dto.internal.ClaimedRouteJob;

public interface RouteJobTransactionService {

    Optional<ClaimedRouteJob> claim(UUID jobId);

    void fail(UUID jobId, String errorMessage);
}