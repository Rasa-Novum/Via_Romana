#version 330
uniform sampler2D Sampler0;
layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat;
    vec4 ColorModulator;
    vec3 ModelOffset;
    mat4 TextureMat;
};
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;
void main() {
    vec4 texel = texture(Sampler0, texCoord0);
    if (texel.a <= 0.0) discard;
    fragColor = vec4(texel.rgb / texel.a, texel.a) * vertexColor * ColorModulator;
}
