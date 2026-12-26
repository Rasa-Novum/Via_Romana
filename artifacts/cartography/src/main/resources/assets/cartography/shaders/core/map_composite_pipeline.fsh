#version 330

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;
uniform sampler2D Sampler3;
uniform sampler2D Sampler4;
uniform sampler2D Sampler5;
uniform sampler2D Sampler6;
uniform sampler2D Sampler7;
uniform sampler2D Sampler8;
uniform sampler2D Sampler9;

layout(std140) uniform MapUniforms {
    vec4 TerrainParams;
    vec4 PlaneGrid;
    vec4 ScopeBounds;
    vec4 PlaneUnits;
    vec4 WeatherParams;
    vec4 CloudColorParams;
    vec4 SunsetColorParams;
    vec4 CameraParams;
    vec4 SunParams;
};

in vec2 texCoord;
out vec4 fragColor;

#moj_import "map_lightmap.glsl"
#moj_import "map_composite_body.glsl"
