float SampleStep;
bool HasObserved;
ivec2 atlasOffset;
float CentreFeather;
#define CloudDensity PlaneUnits.y
#define CameraCenter CameraParams.xy
#define SunDir SunParams.xy
#define SunElevation SunParams.z
#define SunStrength SunParams.w
#define CloudColor CloudColorParams.rgb
#define CloudAlphaScale CloudColorParams.a
#define RainStrength WeatherParams.x
#define StormStrength WeatherParams.y
#define WeatherTime WeatherParams.z
#define RawSkyFactor WeatherParams.w
#define SunsetColor SunsetColorParams.rgb
#define SunsetStrength SunsetColorParams.a
#define ShowLodGrid (TerrainParams.x > 0.5)
#define PathOpacity TerrainParams.w
#define Time TerrainParams.z

// World-space tuning: neither scope size, region residency nor zoom changes cloud size.
const float SeaCloudPotential = 0.75;
const float CloudCoverage = 0.7;
const float CloudRepeatBlocks = 3072.0; // approved 1.5x size
const float CloudEdgeSoftness = 0.12;
const float CloudPathClearing = 0.35;
const float CloudShadowStrength = 0.8;
const float CloudOpticalDepth = 1.125;
const float CloudShadowAltitude = 60.0;
const float CloudSelfShadowStep = 38.0;
const float BaseParallaxShift = 32.0;
const float BaseParallaxCap = 0.14;
const float TopParallaxShift = 72.0;
const float TopParallaxCap = 0.28;
const vec2 CloudWind = vec2(3.0, 1.0); // blocks per second
const vec3 CloudShadow = vec3(0.76, 0.81, 0.87);
const vec3 CloudLight = vec3(1.0, 0.985, 0.96);
const vec2 CloudEvolution = vec2(0.0011, -0.0007);

// Map-space lightning follows global thunder, not nearby bolt entities.
vec3 lightningRandom(vec2 seed) {
    vec3 value = fract(vec3(seed.xyx) * vec3(0.1031, 0.1030, 0.0973));
    value += dot(value, value.yxz + 33.33);
    return fract((value.xxy + value.yzz) * value.zyx);
}

float lightningPulse(float age) {
    return smoothstep(0.0, 0.025, age) * exp(-max(age, 0.0) * 16.0);
}

float cloudLightning(vec2 worldPos, vec2 warp) {
    if (StormStrength <= 0.0) return 0.0;
    const float cellSize = 768.0;
    vec2 cell = floor(worldPos / cellSize);
    float illumination = 0.0;
    // Neighbouring sources can illuminate this cloud without clipping at cell edges.
    for (int y = -1; y <= 1; y++) {
        for (int x = -1; x <= 1; x++) {
            vec2 sourceCell = cell + vec2(x, y);
            vec3 timing = lightningRandom(sourceCell);
            float interval = mix(70.0, 150.0, timing.x);
            float clock = WeatherTime + timing.y * interval;
            float cycle = floor(clock / interval);
            vec3 event = lightningRandom(sourceCell + vec2(cycle * 17.0, cycle * 31.0));
            float age = mod(clock, interval) - 1.0 - event.z * (interval - 2.0);
            if (age < 0.0 || age > 0.9) continue;
            float flash = lightningPulse(age);
            flash += event.x * lightningPulse(age - mix(0.10, 0.22, event.y));
            flash += step(0.65, event.z) * 0.45 * lightningPulse(age - 0.36);
            vec2 centre = (sourceCell + 0.15 + event.xy * 0.7) * cellSize;
            vec2 offset = (worldPos - centre) / mix(160.0, 320.0, event.z);
            offset += warp * 0.65;
            offset.x += offset.y * (event.x - 0.5);
            float distanceSquared = dot(offset, offset);
            float glow = exp(-distanceSquared * 1.8) + 0.3 * exp(-distanceSquared * 0.55);
            glow *= smoothstep(0.0, 80.0, 720.0 - length(worldPos - centre));
            illumination += flash * glow;
        }
    }
    return illumination * StormStrength;
}

vec2 parallaxPos(vec2 worldPos, float heightFrac) {
    return worldPos - (worldPos - CameraCenter) * heightFrac;
}

float parallaxFraction(float shiftBlocks, float maxScreenFrac, float spanWorld) {
    return shiftBlocks / length(vec2(spanWorld, shiftBlocks / maxScreenFrac));
}

vec2 cloudUV(vec2 pos) {
    return (pos - Time * CloudWind) / CloudRepeatBlocks;
}

vec2 cloudWarp(vec2 pos, vec2 evolution) {
    vec2 uv = cloudUV(pos);
    return vec2(texture(Sampler3, uv * 0.47 + evolution).r,
            texture(Sampler3, uv * 0.47 - evolution * 0.73 + vec2(0.37, 0.61)).r) - 0.5;
}

float cloudBodyAt(vec2 pos, vec2 warp) {
    return texture(Sampler3, cloudUV(pos) + warp * 0.18).r;
}

float cloudShapeAt(vec2 pos, vec2 warp, vec2 evolution) {
    vec2 uv = cloudUV(pos);
    float body = texture(Sampler3, uv + warp * 0.18).r;
    float bank = texture(Sampler3, uv * 0.61 + evolution * 0.43 + vec2(0.23, 0.71)).r;
    return mix(body, bank, 0.30);
}

float cloudThreshold(float potential) {
    float rainDensity = CloudDensity * (1.0 + 0.25 * RainStrength);
    return 1.0 - CloudCoverage * rainDensity * potential;
}

float organicClearing(float clearing, vec2 warp) {
    return clamp(clearing + warp.x * 0.60 * clearing * (1.0 - clearing), 0.0, 1.0) * CloudPathClearing;
}

float sliceDensityFromShape(float shape, float z, float threshold) {
    if (z >= 1.0) return 0.0;
    float underbelly = 1.0 - smoothstep(0.0, 0.15, z);
    float dome = smoothstep(0.15, 1.0, z);
    float sliceThreshold = mix(threshold, 1.0, dome * 0.72) + underbelly * 0.065;
    return smoothstep(sliceThreshold, sliceThreshold + CloudEdgeSoftness, shape)
            * (1.0 - smoothstep(0.84, 1.0, z));
}

float cloudSunTransmittance(vec2 pos, float z, float threshold, vec2 warp) {
    if (SunStrength <= 0.0) return 1.0;
    vec2 sunStep = (SunDir / (SunElevation + 0.50)) * CloudSelfShadowStep;
    float sunOcclusion = (z + 0.18 < 1.0 ? sliceDensityFromShape(cloudBodyAt(pos + sunStep, warp), z + 0.18, threshold) : 0.0)
            + (z + 0.36 < 1.0 ? 0.75 * sliceDensityFromShape(cloudBodyAt(pos + 2.0 * sunStep, warp), z + 0.36, threshold) : 0.0);
    return exp(-sunOcclusion * 2.6 * CloudShadowStrength * SunStrength);
}

vec4 cloudLayer(vec2 worldPos, float seaPotential, float clearing, vec3 skyLight, vec3 sunsetTint) {
    if (seaPotential <= 0.0 || CloudDensity <= 0.0) return vec4(0.0);
    float parallaxSpanWorld = max(1.0, 0.42 * max(PlaneGrid.z, PlaneGrid.w) / max(PlaneUnits.x, 0.0001));
    float baseParallax = parallaxFraction(BaseParallaxShift, BaseParallaxCap, parallaxSpanWorld);
    float topParallax = parallaxFraction(TopParallaxShift, TopParallaxCap, parallaxSpanWorld);
    vec2 midPos = parallaxPos(worldPos, mix(baseParallax, topParallax, 0.5));
    vec2 evolution = Time * CloudEvolution;
    vec2 warp = cloudWarp(midPos, evolution);
    float pathReduction = organicClearing(clearing, warp);
    float densityPotential = seaPotential * (1.0 - pathReduction);
    float threshold = cloudThreshold(densityPotential);
    float alphaPotential = seaPotential * (1.0 - pathReduction * 0.45);

    float skyPeak = max(max(skyLight.r, skyLight.g), skyLight.b);
    float cloudLift = RawSkyFactor > 0.0 ? clamp(skyPeak / max(RawSkyFactor, 0.10), 0.0, 6.0) : 1.0;
    vec3 cloudBase = min(vec3(1.0), CloudColor * cloudLift);
    vec3 cloudLit = cloudBase * mix(CloudLight, sunsetTint, SunsetStrength * 0.85);
    vec3 cloudDark = cloudBase * CloudShadow * mix(vec3(1.0), sunsetTint, SunsetStrength * 0.22);
    const int sliceCount = 6;
    float sliceOpticalDepth = CloudOpticalDepth * (4.0 / float(sliceCount));
    float transmittance = 1.0;
    vec3 colour = vec3(0.0);
    float lightningWeight = 0.0;
    for (int i = 0; i < sliceCount; i++) {
        float z = 1.0 - (float(i) + 0.5) / float(sliceCount);
        vec2 slicePos = parallaxPos(worldPos, mix(baseParallax, topParallax, z));
        float d = sliceDensityFromShape(cloudShapeAt(slicePos, warp, evolution), z, threshold);
        if (d <= 0.001) continue;

        float sunLight = cloudSunTransmittance(slicePos, z, threshold, warp);
        float ambientHeight = mix(0.82, 1.0, z);
        float diffuse = mix(0.35, 0.85, z);
        float light = mix(diffuse, sunLight, SunStrength);
        vec3 sliceColor = mix(cloudDark * ambientHeight, cloudLit, light);
        float rim = (1.0 - d) * sunLight * SunStrength * CloudShadowStrength;
        sliceColor += cloudLit * rim * 0.055;

        float sliceAlpha = 1.0 - exp(-d * sliceOpticalDepth);
        float weight = transmittance * sliceAlpha;
        colour += min(vec3(1.0), sliceColor) * weight;
        lightningWeight += weight * mix(0.35, 1.0, 1.0 - z) * (0.55 + d * 0.8);
        transmittance *= 1.0 - sliceAlpha;
        if (transmittance < 0.02) break;
    }
    float coverage = 1.0 - transmittance;
    if (coverage <= 0.0) return vec4(0.0);
    colour += vec3(0.70, 0.75, 1.0) * cloudLightning(midPos, warp) * lightningWeight;
    return vec4(min(vec3(1.0), colour / coverage), coverage * CloudAlphaScale * alphaPotential);
}

float cloudGroundShadow(vec2 worldPos, float seaPotential, float clearing, float blockLight) {
    if (CloudDensity <= 0.0 || SunStrength <= 0.0 || seaPotential <= 0.0) return 0.0;
    vec2 sunPos = worldPos + (SunDir / (SunElevation + 0.45)) * CloudShadowAltitude;
    vec2 evolution = Time * CloudEvolution;
    vec2 warp = cloudWarp(sunPos, evolution);
    float pathReduction = organicClearing(clearing, warp);
    float densityPotential = seaPotential * (1.0 - pathReduction);
    float coverage = sliceDensityFromShape(cloudShapeAt(sunPos, warp, evolution), 0.15, cloudThreshold(densityPotential));
    float alphaPotential = seaPotential * (1.0 - pathReduction * 0.45);
    return coverage * CloudAlphaScale * CloudShadowStrength * SunStrength
            * alphaPotential * (1.0 - blockLight * 0.85);
}

// Terrain colour stays pixel-exact; packed metadata is decoded before interpolation.
vec4 mapTexel(sampler2D image, ivec2 pixel) {
    return texelFetch(image, clamp(pixel, ivec2(0), ivec2(259)) + atlasOffset, 0);
}

// Page table uses four signed world roots sized to the active selection's root level.
ivec4 lookupTerrain(ivec2 tile) {
    int rootLevel = int(CameraParams.z + 0.5);
    int bound = 1 << rootLevel;
    if (tile.x < -bound || tile.x >= bound || tile.y < -bound || tile.y >= bound) return ivec4(0);
    int index = (tile.x < 0 ? 0 : 1) + (tile.y < 0 ? 0 : 2);
    for (int level = rootLevel; level >= 0; level--) {
        ivec4 node = ivec4(floor(texelFetch(Sampler8, ivec2(index & 255, index >> 8), 0) * 255.0 + 0.5));
        if (node.a != 1) return node;
        if (level == 0) break;
        ivec2 child = (tile >> (level - 1)) & 1;
        index = node.r + (node.g << 8) + child.x + 2 * child.y;
    }
    return ivec4(0);
}

// Cached transition data combines source-edge feathering and colour-family knockout in one selection.
vec4 transitionAt(ivec2 at) {
    if (SampleStep > 16.0) return vec4(1.0, 0.0, 0.0, 0.0);
    return HasObserved ? mapTexel(Sampler6, at) : vec4(0.0);
}

vec4 terrainAt(ivec2 at, out float featherOut) {
    if (!HasObserved) {
        featherOut = 0.0;
        return mapTexel(Sampler5, at);
    }
    vec4 transition = transitionAt(at);
    featherOut = transition.r;
    float reveal = transition.r;
    if (reveal <= 0.001) return mapTexel(Sampler5, at);
    if (reveal >= 0.999) return mapTexel(Sampler0, at);
    vec4 world = mapTexel(Sampler0, at);
    vec4 biome = mapTexel(Sampler5, at);
    float coverage = mix(biome.a, world.a, reveal);
    if (coverage <= 0.0) return vec4(0.0);
    if (world.a <= 0.0) return vec4(biome.rgb, coverage);
    if (biome.a <= 0.0) return vec4(world.rgb, coverage);
    int mode = int(round(transition.g * 255.0));
    if (mode >= 253) {
        bool worldWater = mode == 253;
        float morph = 4.0 * reveal * (1.0 - reveal);
        float worldField = mix(worldWater ? 1.0 : 0.0, transition.b, morph);
        float biomeField = mix(worldWater ? 0.0 : 1.0, transition.a, morph);
        float weldedWater = mix(biomeField, worldField, reveal);
        vec3 rgb = weldedWater < 0.5 ? (worldWater ? biome.rgb : world.rgb)
                                    : (worldWater ? world.rgb : biome.rgb);
        if (mode == 255 && weldedWater >= 0.5 && weldedWater < 0.68) {
            // Preserve the original shallow-water checker, anchored to the signed world cell.
            // Each tile starts on an even world cell and has an even gutter.
            rgb = ((at.x + at.y) & 1) == 0 ? vec3(64, 64, 255)/255.0 : vec3(55, 55, 220)/255.0;
        }
        return vec4(rgb, coverage);
    }
    if (mode != 0) return vec4(reveal >= transition.g ? world.rgb : biome.rgb, coverage);
    return vec4(mix(biome.rgb * biome.a, world.rgb * world.a, reveal) / coverage, coverage);
}

// Filter only after resolving the terrain texels; never interpolate between missing samples.
vec4 worldTerrain(vec2 samplePixel, vec2 footprint) {
    ivec2 centrePos = ivec2(floor(samplePixel));
    vec4 centre = terrainAt(centrePos, CentreFeather);
    vec2 p = samplePixel - 0.5;
    ivec2 base = ivec2(floor(p));
    vec2 blend = clamp((fract(p) - 0.5) / clamp(footprint, vec2(0.001), vec2(1.0)) + 0.5, 0.0, 1.0);
    bool exactX = blend.x == 0.0 || blend.x == 1.0;
    bool exactY = blend.y == 0.0 || blend.y == 1.0;
    if (exactX && exactY) return centre;
    float unused;
    if (exactX) {
        int col = base.x + (blend.x == 1.0 ? 1 : 0);
        ivec2 p0 = ivec2(col, base.y);
        ivec2 p1 = ivec2(col, base.y + 1);
        vec4 a = p0 == centrePos ? centre : terrainAt(p0, unused);
        vec4 c = p1 == centrePos ? centre : terrainAt(p1, unused);
        if (min(a.a, c.a) <= 0.0) return centre;
        return vec4(mix(a.rgb, c.rgb, blend.y), centre.a);
    }
    if (exactY) {
        int row = base.y + (blend.y == 1.0 ? 1 : 0);
        ivec2 p0 = ivec2(base.x, row);
        ivec2 p1 = ivec2(base.x + 1, row);
        vec4 a = p0 == centrePos ? centre : terrainAt(p0, unused);
        vec4 b = p1 == centrePos ? centre : terrainAt(p1, unused);
        if (min(a.a, b.a) <= 0.0) return centre;
        return vec4(mix(a.rgb, b.rgb, blend.x), centre.a);
    }
    ivec2 p00 = base;
    ivec2 p10 = base + ivec2(1, 0);
    ivec2 p01 = base + ivec2(0, 1);
    ivec2 p11 = base + ivec2(1, 1);
    vec4 a = p00 == centrePos ? centre : terrainAt(p00, unused);
    vec4 b = p10 == centrePos ? centre : terrainAt(p10, unused);
    vec4 c = p01 == centrePos ? centre : terrainAt(p01, unused);
    vec4 d = p11 == centrePos ? centre : terrainAt(p11, unused);
    if (min(min(a.a,b.a),min(c.a,d.a)) <= 0.0) return centre;
    return vec4(mix(mix(a.rgb, b.rgb, blend.x), mix(c.rgb, d.rgb, blend.x), blend.y), centre.a);
}

vec4 smoothFields(vec2 samplePixel) {
    vec2 coord = samplePixel - 0.5;
    ivec2 base = ivec2(floor(coord));
    vec2 f = fract(coord);
    vec2 s = f * f * (3.0 - 2.0 * f);
    return mix(mix(mapTexel(Sampler2, base),mapTexel(Sampler2, base + ivec2(1,0)),s.x),
            mix(mapTexel(Sampler2, base + ivec2(0,1)),mapTexel(Sampler2, base + ivec2(1,1)),s.x),s.y);
}

float pathBlockLightAt(vec2 samplePixel, float clearing) {
    if (clearing <= 0.0 || CentreFeather <= 0.0) return 0.0;
    vec4 smoothValue = smoothFields(samplePixel);
    return smoothValue.b * smoothValue.a * CentreFeather * clearing;
}

vec3 mapLighting(float blockLight, vec3 skyLight, vec3 sunsetTint) {
    vec3 lit = blockLight > 0.0 ? sampleLightmap(blockLight) : skyLight;
    return lit * mix(vec3(1.0), sunsetTint, SunsetStrength * 0.30 * (1.0 - blockLight));
}

void main() {
    int cloudMode = int(CameraParams.w + 0.5);
    vec2 localWorld = cloudMode == 1
            ? (texCoord * PlaneGrid.zw - PlaneGrid.xy - PlaneUnits.zw) / PlaneUnits.x
            : ((floor(texCoord * PlaneGrid.zw) - PlaneGrid.xy) + (vec2(0.5) - PlaneUnits.zw)) / PlaneUnits.x;
    if (ScopeBounds.z > 0.0 && (any(lessThan(localWorld, vec2(0.0))) || any(greaterThanEqual(localWorld, ScopeBounds.zw)))) {
        fragColor = vec4(0.0);
        return;
    }
    vec2 worldPos = ScopeBounds.xy + localWorld;
    vec2 maskUV = vec2(texCoord.x, 1.0 - texCoord.y);
    float clearing = texture(Sampler1, maskUV).r;
    ivec2 scopeBlock = ivec2(ScopeBounds.xy);
    ivec2 worldTile = (scopeBlock + ivec2(floor(localWorld))) >> 8;
    ivec4 node = lookupTerrain(worldTile);
    bool hasTile = node.a == 2;
    int level = node.b & 31;
    vec2 samplePixel = vec2(0.0);
    vec2 footprint = vec2(1.0);
    if (hasTile) {
        int slot = node.r + (node.g << 8) - 1;
        int columns = textureSize(Sampler5, 0).x / 260;
        atlasOffset = ivec2(slot % columns, slot / columns) * 260;
        HasObserved = (node.b & 128) != 0;
        SampleStep = float(1 << level);
        ivec2 origin = (worldTile >> level) << (8 + level);
        samplePixel = (localWorld + vec2(scopeBlock - origin)) / SampleStep + vec2(2.0);
        footprint = vec2(1.0 / (PlaneUnits.x * SampleStep));
    }
    if (cloudMode == 1) {
        float waterInfluence = 0.0;
        if (hasTile) {
            ivec2 at = ivec2(floor(samplePixel));
            vec4 fields = mapTexel(Sampler2, at);
            waterInfluence = mix(fields.g, fields.r, transitionAt(at).r);
        }
        vec3 cloudSky = sampleLightmap(0.0);
        float sunsetMax = max(max(SunsetColor.r, SunsetColor.g), SunsetColor.b);
        vec3 sunsetTint = sunsetMax > 0.001 ? SunsetColor / sunsetMax : vec3(1.0);
        float seaPotential = 1.0 - waterInfluence * (1.0 - SeaCloudPotential);
        vec4 scaledCloud = cloudLayer(worldPos, seaPotential, clearing, cloudSky, sunsetTint);
        fragColor = vec4(scaledCloud.rgb * scaledCloud.a, scaledCloud.a);
        return;
    }
    vec4 terrain = vec4(0.0);
    float waterInfluence = 0.0;
    float blockLight = 0.0;
    CentreFeather = 0.0;
    if (hasTile) {
        ivec2 at = ivec2(floor(samplePixel));
        terrain = worldTerrain(samplePixel, footprint);
        if (terrain.a > 0.0) {
            vec4 fields = mapTexel(Sampler2,at);
            float feather = CentreFeather;
            waterInfluence = mix(fields.g,fields.r,feather);
            blockLight = fields.b * fields.a * feather;
        }
    }

    vec4 pathSample = texture(Sampler4, maskUV);
    if (terrain.a <= 0.0 && pathSample.a <= 0.0) {
        fragColor = vec4(0.0);
        return;
    }
    vec3 skyLight = sampleLightmap(0.0);
    float sunsetMax = max(max(SunsetColor.r, SunsetColor.g), SunsetColor.b);
    vec3 sunsetTint = sunsetMax > 0.001 ? SunsetColor / sunsetMax : vec3(1.0);
    vec3 finalColor = vec3(0.0);
    float finalAlpha = terrain.a;
    if (terrain.a > 0.0) {
        vec3 terrainLight = mapLighting(blockLight, skyLight, sunsetTint);
        terrain.rgb *= terrainLight;

        float seaPotential = 1.0 - waterInfluence * (1.0 - SeaCloudPotential);
        float groundShadow = cloudGroundShadow(worldPos, seaPotential, clearing, blockLight);
        terrain.rgb *= mix(vec3(1.0), vec3(0.54, 0.60, 0.70), groundShadow);
        if (cloudMode == 2) {
            vec4 preCloud = texture(Sampler9, maskUV);
            finalColor = terrain.rgb * (1.0 - preCloud.a) + preCloud.rgb;
        } else {
            vec4 fogLayer = cloudLayer(worldPos, seaPotential, clearing, skyLight, sunsetTint);
            finalColor = mix(terrain.rgb, fogLayer.rgb, fogLayer.a);
        }
    }

    float strength = pathSample.a;
    if (strength > 0.0) {
        float pathBlockLight = terrain.a > 0.0 ? pathBlockLightAt(samplePixel, clearing) : 0.0;
        vec3 pathLight = mapLighting(pathBlockLight, skyLight, sunsetTint);
        vec3 pathColour = pathSample.rgb * pathLight;
        float pathAlpha = strength * PathOpacity;
        finalAlpha = pathAlpha + finalAlpha * (1.0 - pathAlpha);
        finalColor = finalAlpha > 0.0
                ? (pathColour * pathAlpha + finalColor * terrain.a * (1.0 - pathAlpha)) / finalAlpha
                : vec3(0.0);
    }

    if (ShowLodGrid && hasTile) {
        vec2 tilePos = samplePixel - vec2(2.0);
        vec2 edge = min(tilePos, vec2(256.0) - tilePos) / footprint;
        float line = 1.0 - smoothstep(0.5, 1.5, min(edge.x, edge.y));
        vec3 color = 0.55 + 0.45 * cos(float(level) * 2.4 + vec3(3.14, 1.05, -1.05));
        finalColor = mix(finalColor, color, 0.9 * line);
    }

    fragColor = vec4(finalColor * finalAlpha, finalAlpha);
}
