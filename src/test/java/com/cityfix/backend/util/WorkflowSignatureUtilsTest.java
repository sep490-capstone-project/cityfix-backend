package com.cityfix.backend.util;

import com.cityfix.backend.exception.AppException;
import com.cityfix.backend.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowSignatureUtilsTest {

    @Test
    @DisplayName("buildSignature_differentOrdersAndDuplicates_producesIdenticalDeterministicSignature")
    void buildSignature_differentOrdersAndDuplicates_producesIdenticalDeterministicSignature() {
        UUID idA = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID idB = UUID.fromString("99999999-9999-9999-9999-999999999999");

        String sig1 = WorkflowSignatureUtils.buildSignature(List.of(idB, idA));
        String sig2 = WorkflowSignatureUtils.buildSignature(List.of(idA, idB, idA));

        assertThat(sig1).isEqualTo("11111111-1111-1111-1111-111111111111,99999999-9999-9999-9999-999999999999");
        assertThat(sig2).isEqualTo(sig1);
    }

    @Test
    @DisplayName("buildSignature_nullOrEmptyOrContainsNullElement_throwsValidationError")
    void buildSignature_nullOrEmptyOrContainsNullElement_throwsValidationError() {
        UUID idA = UUID.fromString("11111111-1111-1111-1111-111111111111");

        assertThatThrownBy(() -> WorkflowSignatureUtils.buildSignature(null))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> WorkflowSignatureUtils.buildSignature(Collections.emptyList()))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> WorkflowSignatureUtils.buildSignature(Arrays.asList(null, null)))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);

        assertThatThrownBy(() -> WorkflowSignatureUtils.buildSignature(Arrays.asList(idA, null)))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }

    @Test
    @DisplayName("buildSignature_max27AllowedAndOver27ThrowsValidationError")
    void buildSignature_max27AllowedAndOver27ThrowsValidationError() {
        List<UUID> exactly27 = new ArrayList<>();
        for (int i = 0; i < 27; i++) {
            exactly27.add(UUID.randomUUID());
        }
        String sig27 = WorkflowSignatureUtils.buildSignature(exactly27);
        assertThat(sig27.length()).isLessThanOrEqualTo(WorkflowSignatureUtils.MAX_SIGNATURE_LENGTH);

        List<UUID> twentyEight = new ArrayList<>(exactly27);
        twentyEight.add(UUID.randomUUID());
        assertThatThrownBy(() -> WorkflowSignatureUtils.buildSignature(twentyEight))
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.VALIDATION_ERROR);
    }
}
