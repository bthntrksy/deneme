package com.tripoqus.service.impl;

import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.repository.VoteRepository;
import com.tripoqus.service.ActiveVoteQuery;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class ActiveVoteQueryImpl implements ActiveVoteQuery {

    private final VoteRepository voteRepository;

    public ActiveVoteQueryImpl(VoteRepository voteRepository) {
        this.voteRepository = voteRepository;
    }

    @Override
    public Optional<Summary> findActive(UUID groupId) {
        if (groupId == null) {
            return Optional.empty();
        }

        OffsetDateTime now = OffsetDateTime.now();
        return voteRepository.findByGroup_IdAndStatus(groupId, VoteStatus.ACTIVE)
            .filter(vote -> vote.getExpiresAt() != null && vote.getExpiresAt().isAfter(now))
            .map(vote -> new Summary(
                vote.getId(),
                vote.getBaseRouteVersion(),
                vote.getDayNumber(),
                vote.getTotalEligibleVoters(),
                vote.getApproveCount(),
                vote.getRejectCount(),
                vote.getExpiresAt()
            ));
    }
}