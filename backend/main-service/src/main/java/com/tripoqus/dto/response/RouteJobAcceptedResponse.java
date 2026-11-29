package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import java.util.UUID;

/** Response to POST /routes/generate (202 Accepted). */
public record RouteJobAcceptedResponse(UUID jobId, RouteGenerationJobStatus status) {}
