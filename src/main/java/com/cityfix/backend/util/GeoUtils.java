package com.cityfix.backend.util;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public final class GeoUtils {

    private static final double EARTH_RADIUS_METERS = 6_371_000.0;

    private GeoUtils() {
    }

    public record WardLocationFilter(String rawWard, String wardPattern, String province) {}

    /**
     * Tính khoảng cách đường chim bay (mét) giữa hai tọa độ WGS-84 theo công thức Haversine.
     */
    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);

        double rLat1 = Math.toRadians(lat1);
        double rLat2 = Math.toRadians(lat2);

        double sinHalfLat = Math.sin(dLat / 2.0);
        double sinHalfLon = Math.sin(dLon / 2.0);

        double a = sinHalfLat * sinHalfLat
                + Math.cos(rLat1) * Math.cos(rLat2) * sinHalfLon * sinHalfLon;
        double c = 2.0 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0.0, 1.0 - a)));

        return EARTH_RADIUS_METERS * c;
    }

    /**
     * Chuẩn hóa tên Phường/Xã/Thị trấn/Đặc khu và Tỉnh/Thành phố đồng nhất giữa
     * user_address, user_temporary_address, administrative_boundary và ticket_location.
     */
    public static Optional<WardLocationFilter> buildWardLocationFilter(String ward, String province) {
        if (ward == null || ward.isBlank()) {
            return Optional.empty();
        }

        String rawWard = ward.trim().replaceAll("\\s+", " ");
        String numericPrefix;
        if (rawWard.matches("(?iu)^(xã|x\\.)\\s*.*")) {
            numericPrefix = "Xã ";
        } else if (rawWard.matches("(?iu)^(thị\\s+trấn|tt\\.)\\s*.*")) {
            numericPrefix = "Thị trấn ";
        } else if (rawWard.matches("(?iu)^đặc\\s+khu\\s+.*")) {
            numericPrefix = "Đặc khu ";
        } else {
            numericPrefix = "Phường ";
        }

        String coreWard = rawWard
                .replaceFirst("^(?iu)(Phường|Xã|Thị\\s+trấn|Đặc\\s+khu|TT\\.|P\\.|X\\.)\\s*", "")
                .trim();

        if (coreWard.isEmpty()) {
            return Optional.empty();
        }

        // Nếu phần tên lõi chỉ là số (VD: "1", "2", "10"), giữ tiền tố hành chính gốc để tránh khớp nhầm số nhà
        String wardPattern = coreWard.matches("^\\d+$")
                ? numericPrefix + coreWard
                : coreWard;

        String normalizedProvince = normalizeProvince(province);
        return Optional.of(new WardLocationFilter(rawWard, wardPattern, normalizedProvince));
    }

    public static String normalizeProvince(String province) {
        if (province == null || province.isBlank()) {
            return "";
        }
        String normalized = province.trim()
                .replaceAll("\\s+", " ")
                .replaceFirst("^(?iu)(thành\\s+phố|tp\\.|tp|tỉnh)\\s*", "")
                .trim();
        if ("HCM".equalsIgnoreCase(normalized) || "TPHCM".equalsIgnoreCase(normalized)) {
            return "Hồ Chí Minh";
        }
        return normalized;
    }

    /**
     * Trích xuất tên Phường/Xã/Thị trấn/Đặc khu từ chuỗi địa chỉ dạng "Số nhà, Phường X, Thành phố Y".
     */
    public static Optional<WardLocationFilter> extractWardFilterFromAddress(String address) {
        if (address == null || address.isBlank()) {
            return Optional.empty();
        }
        String[] parts = address.split(",");
        String foundWard = null;
        String foundProvince = null;

        for (String rawPart : parts) {
            String part = rawPart.trim();
            if (part.isEmpty()) {
                continue;
            }
            if (foundWard == null && part.matches("(?iu)^(phường|p\\.|xã|x\\.|thị\\s+trấn|tt\\.|đặc\\s+khu)\\s*\\S+.*")) {
                foundWard = part;
            } else if (part.matches("(?iu)^(thành\\s+phố|tp\\.|tp|tỉnh)\\s*\\S+.*")
                    || part.equalsIgnoreCase("Hồ Chí Minh")
                    || part.equalsIgnoreCase("Hà Nội")
                    || part.equalsIgnoreCase("Đà Nẵng")
                    || part.equalsIgnoreCase("Cần Thơ")
                    || part.equalsIgnoreCase("Hải Phòng")
                    || part.equalsIgnoreCase("Huế")) {
                foundProvince = part;
            }
        }

        if (foundWard == null) {
            return Optional.empty();
        }
        return buildWardLocationFilter(foundWard, foundProvince);
    }

    /**
     * Sinh danh sách các biến thể tên phường/xã/thị trấn/đặc khu (chữ thường, đã trim)
     * để dùng với điều kiện SQL `LOWER(TRIM(ward)) IN (:wardCandidates)` ăn trực tiếp Functional B-Tree Index.
     */
    public static List<String> buildWardMatchCandidates(WardLocationFilter filter) {
        if (filter == null || filter.wardPattern() == null || filter.wardPattern().isBlank()) {
            return List.of("__NONE__");
        }

        Set<String> candidates = new LinkedHashSet<>();
        String rawLower = filter.rawWard() != null ? filter.rawWard().trim().toLowerCase(Locale.ROOT) : "";
        String patternLower = filter.wardPattern().trim().toLowerCase(Locale.ROOT);

        if (!rawLower.isEmpty()) {
            candidates.add(rawLower);
        }
        candidates.add(patternLower);

        if (patternLower.startsWith("phường ")) {
            String num = patternLower.substring("phường ".length()).trim();
            candidates.add("p. " + num);
            candidates.add("p." + num);
        } else if (patternLower.startsWith("xã ")) {
            String num = patternLower.substring("xã ".length()).trim();
            candidates.add("x. " + num);
            candidates.add("x." + num);
        } else if (patternLower.startsWith("thị trấn ")) {
            String num = patternLower.substring("thị trấn ".length()).trim();
            candidates.add("tt. " + num);
            candidates.add("tt." + num);
        } else if (patternLower.startsWith("đặc khu ")) {
            // Đã có rawLower và patternLower ("đặc khu ...")
        } else {
            candidates.add("phường " + patternLower);
            candidates.add("p. " + patternLower);
            candidates.add("p." + patternLower);
            candidates.add("xã " + patternLower);
            candidates.add("x. " + patternLower);
            candidates.add("x." + patternLower);
            candidates.add("thị trấn " + patternLower);
            candidates.add("tt. " + patternLower);
            candidates.add("tt." + patternLower);
            candidates.add("đặc khu " + patternLower);
        }

        return new ArrayList<>(candidates);
    }
}
