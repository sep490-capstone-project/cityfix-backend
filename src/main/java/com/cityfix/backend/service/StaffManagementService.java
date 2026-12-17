package com.cityfix.backend.service;

import com.cityfix.backend.model.dto.request.UpdateStaffAvailabilityRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffLocationRequest;
import com.cityfix.backend.model.dto.request.UpdateStaffSpecialtiesRequest;
import com.cityfix.backend.model.dto.response.StaffDispatchProfileResponse;

import java.util.UUID;

public interface StaffManagementService {

    StaffDispatchProfileResponse getStaffDispatchProfile(UUID staffId);

    StaffDispatchProfileResponse updateStaffSpecialties(UUID staffId, UpdateStaffSpecialtiesRequest request);

    StaffDispatchProfileResponse updateStaffAvailability(UUID staffId, UpdateStaffAvailabilityRequest request);

    StaffDispatchProfileResponse updateMyLocation(UpdateStaffLocationRequest request);
}
