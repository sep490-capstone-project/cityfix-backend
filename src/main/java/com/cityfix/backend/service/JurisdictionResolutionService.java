package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.response.JurisdictionResolutionResponse;

import java.util.List;
import java.util.UUID;

public interface JurisdictionResolutionService {

    JurisdictionResolutionResponse resolveJurisdiction(double latitude, double longitude, UUID categoryId);

    List<JurisdictionResolutionResponse> resolveAllJurisdictions(double latitude, double longitude);
}

