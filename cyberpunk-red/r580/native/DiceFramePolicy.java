package com.braseiro.cyberpunkred.dice;

/** Rendering quality and bounded fixed-step scheduling; never chooses a die face. */
public final class DiceFramePolicy {
    public static final double MAX_DEBT_SECONDS = 0.50;
    public static final int MAX_STEPS_PER_FRAME = 60;
    private int quality = 2, slow = 0, fast = 0;
    public int quality() { return quality; }

    public int observeFrame(double millis) {
        if (!Double.isFinite(millis) || millis <= 0) return quality;
        if (millis >= 80) {
            fast = 0;
            if (++slow >= 2) { quality = 0; slow = 0; }
        } else if (millis >= 34) {
            fast = 0;
            if (++slow >= 3) { quality = Math.max(0, quality - 1); slow = 0; }
        } else if (millis <= 20) {
            slow = 0;
            if (++fast >= 45) { quality = Math.min(2, quality + 1); fast = 0; }
        } else {
            slow = 0; fast = 0;
        }
        return quality;
    }

    public static double accumulate(double debt, double elapsed) {
        double validDebt = Double.isFinite(debt) ? Math.max(0, debt) : 0;
        double validElapsed = Double.isFinite(elapsed) ? Math.max(0, elapsed) : 0;
        return Math.min(MAX_DEBT_SECONDS, validDebt + validElapsed);
    }
}
