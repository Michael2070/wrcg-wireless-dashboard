package com.pacenote.wrcgdash;

final class TelemetryFrame {
    /** WRCG 轮速；speedKph 是保持 WebSocket 兼容性的旧字段名。 */
    final float speedKph;
    final float rpm;
    final float maxRpm;
    final String gear;
    final float throttle;
    final float brake;
    final float clutch;
    final float steering;
    /** 各轮胎接地点对地速度；wheelSpeedsKph 是保持兼容性的旧字段名。 */
    final float[] wheelSpeedsKph;
    final float stageTimeMs;
    final float stageProgress;
    final float stageDistanceKm;
    final float stageLengthKm;

    TelemetryFrame(
        float speedKph,
        float rpm,
        float maxRpm,
        String gear,
        float throttle,
        float brake,
        float clutch,
        float steering,
        float[] wheelSpeedsKph,
        float stageTimeMs,
        float stageProgress,
        float stageDistanceKm,
        float stageLengthKm
    ) {
        this.speedKph = speedKph;
        this.rpm = rpm;
        this.maxRpm = maxRpm;
        this.gear = gear;
        this.throttle = throttle;
        this.brake = brake;
        this.clutch = clutch;
        this.steering = steering;
        this.wheelSpeedsKph = wheelSpeedsKph == null
            ? new float[]{0f, 0f, 0f, 0f}
            : wheelSpeedsKph;
        this.stageTimeMs = stageTimeMs;
        this.stageProgress = stageProgress;
        this.stageDistanceKm = stageDistanceKm;
        this.stageLengthKm = stageLengthKm;
    }
}
