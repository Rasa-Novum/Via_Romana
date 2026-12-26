#version 150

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

uniform vec4 TerrainParams;
uniform vec4 PlaneGrid;
uniform vec4 ScopeBounds;
uniform vec4 PlaneUnits;
uniform vec4 WeatherParams;
uniform vec4 CloudColorParams;
uniform vec4 SunsetColorParams;
uniform vec4 CameraParams;
uniform vec4 SunParams;

in vec2 texCoord;
out vec4 fragColor;

#moj_import "map_lightmap.glsl"
#moj_import "map_composite_body.glsl"
