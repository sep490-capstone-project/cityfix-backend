package com.cityfix.backend.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class GeoUtilsTest {

    @Test
    @DisplayName("haversineMeters_samePoint_returnsZero")
    void haversineMeters_samePoint_returnsZero() {
        double dist = GeoUtils.haversineMeters(10.7769, 106.7009, 10.7769, 106.7009);
        assertThat(dist).isCloseTo(0.0, within(0.01));
    }

    @Test
    @DisplayName("haversineMeters_knownDistance_returnsAccurateMeters")
    void haversineMeters_knownDistance_returnsAccurateMeters() {
        // ~111.19m for 0.001 degree latitude
        double dist = GeoUtils.haversineMeters(10.7769, 106.7009, 10.7779, 106.7009);
        assertThat(dist).isBetween(105.0, 118.0);
    }

    @Test
    @DisplayName("buildWardLocationFilter_handlesStandardAndSpecialPrefixes")
    void buildWardLocationFilter_handlesStandardAndSpecialPrefixes() {
        Optional<GeoUtils.WardLocationFilter> dacKhu = GeoUtils.buildWardLocationFilter("Đặc khu Côn Đảo", "TP.HCM");
        assertThat(dacKhu).isPresent();
        assertThat(dacKhu.get().wardPattern()).isEqualTo("Côn Đảo");
        assertThat(dacKhu.get().province()).isEqualTo("Hồ Chí Minh");

        Optional<GeoUtils.WardLocationFilter> xaAbbrev = GeoUtils.buildWardLocationFilter("X. Cần Giờ", "Thành phố Hồ Chí Minh");
        assertThat(xaAbbrev).isPresent();
        assertThat(xaAbbrev.get().wardPattern()).isEqualTo("Cần Giờ");
        assertThat(xaAbbrev.get().province()).isEqualTo("Hồ Chí Minh");

        Optional<GeoUtils.WardLocationFilter> numericWard = GeoUtils.buildWardLocationFilter("Phường 10", "TPHCM");
        assertThat(numericWard).isPresent();
        assertThat(numericWard.get().wardPattern()).isEqualTo("Phường 10");
        assertThat(numericWard.get().province()).isEqualTo("Hồ Chí Minh");

        Optional<GeoUtils.WardLocationFilter> numericXa = GeoUtils.buildWardLocationFilter("X. 5", "Tỉnh Long An");
        assertThat(numericXa).isPresent();
        assertThat(numericXa.get().wardPattern()).isEqualTo("Xã 5");
        assertThat(numericXa.get().province()).isEqualTo("Long An");
    }

    @Test
    @DisplayName("buildWardMatchCandidates_includesDacKhuAndAbbreviations_andProtectsNumericWard")
    void buildWardMatchCandidates_includesDacKhuAndAbbreviations_andProtectsNumericWard() {
        GeoUtils.WardLocationFilter dacKhu = GeoUtils.buildWardLocationFilter("Đặc khu Côn Đảo", "TP.HCM").orElseThrow();
        List<String> candidates = GeoUtils.buildWardMatchCandidates(dacKhu);
        assertThat(candidates).contains("đặc khu côn đảo", "côn đảo", "phường côn đảo", "x. côn đảo", "xã côn đảo");

        GeoUtils.WardLocationFilter numericWard = GeoUtils.buildWardLocationFilter("Phường 10", "TP.HCM").orElseThrow();
        List<String> numericCandidates = GeoUtils.buildWardMatchCandidates(numericWard);
        assertThat(numericCandidates).contains("phường 10", "p. 10", "p.10");
        assertThat(numericCandidates).doesNotContain("10");
    }

    @Test
    @DisplayName("extractWardFilterFromAddress_extractsDacKhuAndWardCorrectly")
    void extractWardFilterFromAddress_extractsDacKhuAndWardCorrectly() {
        Optional<GeoUtils.WardLocationFilter> res = GeoUtils.extractWardFilterFromAddress(
                "Đường Tôn Đức Thắng, Đặc khu Côn Đảo, TP. Hồ Chí Minh"
        );
        assertThat(res).isPresent();
        assertThat(res.get().wardPattern()).isEqualTo("Côn Đảo");
        assertThat(res.get().province()).isEqualTo("Hồ Chí Minh");
    }
}

