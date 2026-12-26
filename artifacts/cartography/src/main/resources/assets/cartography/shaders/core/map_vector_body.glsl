const float VectorTieBias = 0.00137;

float vectorCoverage(vec2 uv) {
    float rawCode = floor(uv.y / 8.0 + 0.5);
    bool pixelated = rawCode >= 256.0;
    float code = pixelated ? rawCode - 256.0 : rawCode;
    if (code == 0.0) return 1.0;
    float across = abs(uv.y - rawCode * 8.0);
    float edgeAA = pixelated ? 0.0 : max(fwidth(uv.y) * 0.5, 0.001);
    float coverage = pixelated
            ? 1.0 - step(1.0 - VectorTieBias, across)
            : 1.0 - smoothstep(1.0 - edgeAA, 1.0 + edgeAA, across);
    if (code > 1.0) {
        bool rail = code > 101.0;
        float duty = (code - (rail ? 101.0 : 1.0)) / 100.0;
        float phase = abs(fract(uv.x + 0.5) - 0.5);
        float pattern;
        if (pixelated) {
            pattern = duty >= 1.0 ? 1.0 : 1.0 - step(duty * 0.5 - VectorTieBias, phase);
            if (rail) {
                float rails = 1.0 - step(0.22 - VectorTieBias, abs(across - 0.68));
                pattern = max(pattern, rails);
            }
        } else {
            float phaseAA = max(fwidth(uv.x) * 0.5, 0.001);
            pattern = duty >= 1.0 ? 1.0 : 1.0 - smoothstep(duty * 0.5 - phaseAA, duty * 0.5 + phaseAA, phase);
            if (rail) {
                float rails = 1.0 - smoothstep(0.18 - edgeAA, 0.18 + edgeAA, abs(across - 0.63));
                pattern = max(pattern, rails);
            }
        }
        coverage *= pattern;
    }
    return coverage;
}
