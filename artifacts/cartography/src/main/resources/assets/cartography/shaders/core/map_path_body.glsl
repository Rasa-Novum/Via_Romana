const float CoverageTieBias = 0.00137;

void main() {
    if (Clearance >= 0.0) {
        // Full, unanimated charted chunks. Match the square reveal metric, not the visible line.
        float distanceToChunkCentre = max(abs(linePosition.x), abs(linePosition.y));
        float clearing = 1.0 - smoothstep(Clearance, Radius, distanceToChunkCentre);
        fragColor = vec4(clearing, 0.0, 0.0, 0.0);
        // 26.1 selects strongest clearing with nearest depth instead of unsupported MAX blending.
        gl_FragDepth = 1.0 - clearing;
    } else {
        float distanceToLine = length(vec2(max(abs(linePosition.x) - halfLength, 0.0), linePosition.y));
        // Break integer/half-integer pixel-grid ties against barycentric drift; keep binary GUI-pixel coverage.
        float coverage = 1.0 - step(Radius - CoverageTieBias, distanceToLine);
        int dashByte = int(floor(dashData.a * 255.0 + 0.5));
        if (dashByte > 0) {
            float period = max(10.0, Radius * 8.0);
            float phase = linePosition.x + halfLength + (float(dashByte - 1) / 254.0) * period;
            coverage *= 1.0 - step(period * 0.6, mod(phase, period));
        }
        if (coverage <= 0.0) {
            discard;
        }
        fragColor = vec4(dashData.rgb, coverage);
        gl_FragDepth = 0.5;
    }
}
