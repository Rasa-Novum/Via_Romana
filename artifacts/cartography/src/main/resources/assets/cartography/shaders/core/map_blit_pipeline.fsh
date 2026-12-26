#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform sampler2D Sampler2;

layout(std140) uniform MapUniforms {
    vec4 SourceUV;
    vec4 BackgroundGrid;
    vec4 FadeBounds;
    vec4 BlitParams;
    vec4 CutoutBounds;
    vec4 BottomCutoutBounds;
};

in vec2 texCoord;
out vec4 fragColor;

#moj_import "map_blit_body.glsl"
