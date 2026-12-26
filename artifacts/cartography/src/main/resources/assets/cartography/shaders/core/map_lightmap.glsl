vec3 sampleLightmap(float blockLight, float skyLight) {
    vec4 texel = texture(Sampler7, vec2((blockLight * 15.0 + 0.5) / 16.0, (skyLight * 15.0 + 0.5) / 16.0));
    return texel.a > 0.0 ? texel.rgb : vec3(1.0);
}

vec3 sampleLightmap(float blockLight) {
    return sampleLightmap(blockLight, 1.0);
}
