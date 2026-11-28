package com.trustworthyq.core.collection.scoring;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties("app.aging")
public record AgingRules(int recentDays, int coolingDays, int unusedDays, int auditLagDays,
                         double recentUsage, double coolingUsage, double unusedUsage,
                         int oldYears, long smallBytes, double duplicateWeight, double nameWeight,
                         double folderWeight, double ownerWeight, double oldWeight, double smallWeight,
                         int coolingScore, int obsoleteScore, List<String> nameMarkers, List<String> folderMarkers) {
    public AgingRules {
        if (recentDays < 0 || coolingDays <= 0 || unusedDays <= 0
                || recentDays > coolingDays || coolingDays > unusedDays || auditLagDays < 0) {
            throw new IllegalArgumentException("Usage windows must be non-negative and ordered recent <= cooling <= unused");
        }
        if (!unit(recentUsage) || !unit(coolingUsage) || !unit(unusedUsage)) {
            throw new IllegalArgumentException("U values must be finite and between 0 and 1");
        }
        if (oldYears < 0 || smallBytes < 0) {
            throw new IllegalArgumentException("ROT age and size limits must be non-negative");
        }
        if (!unit(duplicateWeight) || !unit(nameWeight) || !unit(folderWeight)
                || !unit(ownerWeight) || !unit(oldWeight) || !unit(smallWeight)) {
            throw new IllegalArgumentException("ROT weights must be finite and between 0 and 1");
        }
        if (coolingScore < 0 || obsoleteScore > 100 || coolingScore >= obsoleteScore) {
            throw new IllegalArgumentException("Score thresholds must satisfy 0 <= cooling < obsolete <= 100");
        }
        nameMarkers = markers(nameMarkers, "nameMarkers");
        folderMarkers = markers(folderMarkers, "folderMarkers");
    }

    private static boolean unit(double value) {
        return Double.isFinite(value) && value >= 0 && value <= 1;
    }

    private static List<String> markers(List<String> values, String name) {
        if (values == null || values.stream().anyMatch(value -> value == null || value.isBlank())) {
            throw new IllegalArgumentException(name + " must contain only non-blank markers");
        }
        return List.copyOf(values);
    }
}
