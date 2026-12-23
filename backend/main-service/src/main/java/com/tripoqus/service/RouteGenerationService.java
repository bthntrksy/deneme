package com.tripoqus.service;

import com.tripoqus.dto.internal.ClaimedRouteJob;

public interface RouteGenerationService {

    void process(ClaimedRouteJob job);
}