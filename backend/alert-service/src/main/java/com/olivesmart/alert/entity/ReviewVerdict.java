package com.olivesmart.alert.entity;

public enum ReviewVerdict {
    CONFIRMED,
    REJECTED,
    INDETERMINATE;

    public AlertStatus toAlertStatus() {
        return switch (this) {
            case CONFIRMED -> AlertStatus.CONFIRMED;
            case REJECTED -> AlertStatus.REJECTED;
            case INDETERMINATE -> AlertStatus.INDETERMINATE;
        };
    }
}
