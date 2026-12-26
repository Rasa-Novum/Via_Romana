#version 150
uniform float Radius;
uniform float Clearance;
in vec2 linePosition;
flat in float halfLength;
flat in vec4 dashData;
out vec4 fragColor;
#moj_import "map_path_body.glsl"
