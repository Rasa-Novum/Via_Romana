#version 330
layout(std140) uniform PathUniforms { vec4 ViewAndRadius; };
#define Radius ViewAndRadius.z
#define Clearance ViewAndRadius.w
in vec2 linePosition;
flat in float halfLength;
flat in vec4 dashData;
out vec4 fragColor;
#moj_import "map_path_body.glsl"
