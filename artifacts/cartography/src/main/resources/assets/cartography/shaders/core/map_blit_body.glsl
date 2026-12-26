vec4 sharpBilinear(vec2 uv) {
    vec2 size = vec2(textureSize(Sampler0, 0));
    vec2 pixel = uv * size - 0.5;
    vec2 footprint = clamp(fwidth(pixel), vec2(0.001), vec2(1.0));
    vec2 blend = clamp((fract(pixel) - 0.5) / footprint + 0.5, 0.0, 1.0);
    return texture(Sampler0, (floor(pixel) + 0.5 + blend) / size);
}

float cutoutDistance(vec2 centre, vec4 bounds, bool bottom) {
    float r = clamp(bounds.w, 0.0, bounds.z);
    vec2 q = vec2(abs(centre.x - bounds.x) - (bounds.z - r),
                  (bottom ? bounds.y - centre.y : centre.y - bounds.y) + r);
    return length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

void main() {
    vec2 uv = SourceUV.xy + texCoord * SourceUV.zw;
    vec4 world = sharpBilinear(vec2(uv.x, 1.0 - uv.y));
    vec4 overlays = texture(Sampler1, vec2(texCoord.x, 1.0 - texCoord.y));
    vec2 backgroundPixel = floor(BackgroundGrid.xy + texCoord * BackgroundGrid.zw);
    vec2 centre = backgroundPixel + 0.5;
    vec2 edge = min(centre - FadeBounds.xy, FadeBounds.zw - centre);
    float opacity = 1.0;
    if (BlitParams.x > 0.0) {
        vec2 fade = edge / BlitParams.xy;
        float mask = min(fade.x, fade.y);
        if (CutoutBounds.z > 0.0) {
            mask = min(mask, cutoutDistance(centre, CutoutBounds, false) / max(BlitParams.y, 0.0001));
        }
        if (BottomCutoutBounds.z > 0.0) {
            mask = min(mask, cutoutDistance(centre, BottomCutoutBounds, true) / max(BlitParams.y, 0.0001));
        }
        opacity = smoothstep(0.0, 1.0, mask);
        if (BlitParams.z > 0.0) {
            ivec2 noiseSize = textureSize(Sampler2, 0);
            ivec2 noisePixel = ivec2(mod(backgroundPixel, vec2(noiseSize)));
            float grain = texelFetch(Sampler2, noisePixel, 0).r - 0.5;
            opacity += grain * 1.2 * BlitParams.z * opacity * (1.0 - opacity);
        }
    }
    // Both layers are premultiplied. The overlay already carries its own lighting.
    world = vec4(world.rgb * ColorModulator.rgb, world.a) * BlitParams.w;
    vec4 map = overlays + world * (1.0 - overlays.a);
    fragColor = vec4(map.rgb / max(map.a, 0.00001), map.a * opacity);
}
