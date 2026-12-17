package com.cityfix.backend.mapper;

import com.cityfix.backend.model.dto.request.SubCategoryRequest;
import com.cityfix.backend.model.dto.response.SubCategoryResponse;
import com.cityfix.backend.model.entity.SubCategory;
import com.cityfix.backend.model.entity.TicketSubCategory;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.util.List;

@Mapper(componentModel = "spring")
public interface SubCategoryMapper {
    @Mapping(target = "categoryId", source = "category.categoryId")
    @Mapping(target = "isActive", source = "active")
    @Mapping(target = "defaultLevel", expression = "java(subCategory.getDefaultLevel() != null ? subCategory.getDefaultLevel() : com.cityfix.backend.model.enums.ManagementLevel.WARD)")
    SubCategoryResponse toResponse(SubCategory subCategory);
    
    @Mapping(target = "category", ignore = true)
    @Mapping(target = "subCategoryId", ignore = true)
    @Mapping(target = "sla", ignore = true)
    @Mapping(target = "isActive", source = "isActive")
    @Mapping(target = "defaultLevel", expression = "java(request.getDefaultLevel() != null ? request.getDefaultLevel() : com.cityfix.backend.model.enums.ManagementLevel.WARD)")
    SubCategory toEntity(SubCategoryRequest request);

    @Mapping(target = "category", ignore = true)
    @Mapping(target = "subCategoryId", ignore = true)
    @Mapping(target = "sla", ignore = true)
    @Mapping(target = "active", source = "isActive")
    void updateEntityFromRequest(SubCategoryRequest request, @org.mapstruct.MappingTarget SubCategory subCategory);

    default SubCategoryResponse toResponse(TicketSubCategory ticketSubCategory) {
        if (ticketSubCategory == null || ticketSubCategory.getSubCategory() == null) {
            return null;
        }
        return toResponse(ticketSubCategory.getSubCategory());
    }

    List<SubCategoryResponse> toResponseList(List<TicketSubCategory> ticketSubCategories);
}
