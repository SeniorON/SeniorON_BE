package com.example.senioron.domain.policy.support;

import java.math.BigInteger;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public final class AppVersion implements Comparable<AppVersion> {

    private static final Pattern FORMAT = Pattern.compile("\\d+(?:\\.\\d+)*");

    private final List<BigInteger> segments;

    private AppVersion(List<BigInteger> segments) {
        this.segments = segments;
    }

    public static boolean isValid(String value) {
        return value != null && FORMAT.matcher(value).matches();
    }

    public static AppVersion from(String value) {
        if (!isValid(value)) {
            throw new IllegalArgumentException("Invalid app version: " + value);
        }

        return new AppVersion(Arrays.stream(value.split("\\."))
                .map(BigInteger::new)
                .toList());
    }

    @Override
    public int compareTo(AppVersion other) {
        int segmentCount = Math.max(segments.size(), other.segments.size());
        for (int index = 0; index < segmentCount; index++) {
            BigInteger left = index < segments.size() ? segments.get(index) : BigInteger.ZERO;
            BigInteger right = index < other.segments.size() ? other.segments.get(index) : BigInteger.ZERO;
            int comparison = left.compareTo(right);
            if (comparison != 0) {
                return comparison;
            }
        }
        return 0;
    }
}
