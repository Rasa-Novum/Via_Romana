#version 150

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

uniform vec4 ColorModulator;
uniform vec4 SourceUV;
uniform vec4 BackgroundGrid;
uniform vec4 FadeBounds;
uniform vec4 BlitParams;
uniform vec4 CutoutBounds;
uniform vec4 BottomCutoutBounds;

in vec2 texCoord;
out vec4 fragColor;

#moj_import "map_blit_body.glsl"
