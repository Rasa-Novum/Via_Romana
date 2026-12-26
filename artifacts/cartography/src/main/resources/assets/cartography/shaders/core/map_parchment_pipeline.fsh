#version 330

#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 parchment = texture(Sampler0, texCoord);
    if (parchment.a <= 0.0) discard;
    fragColor = vec4(parchment.rgb * ColorModulator.rgb, parchment.a * ColorModulator.a);
}
