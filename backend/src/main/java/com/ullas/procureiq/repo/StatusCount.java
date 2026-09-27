package com.ullas.procureiq.repo;

import com.ullas.procureiq.domain.RequestStatus;

public interface StatusCount {

    RequestStatus getStatus();

    Long getCount();
}
