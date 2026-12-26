#version 150

uniform sampler2D Sampler0;
uniform vec3 GuiTint;
uniform float Opacity;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 parchment = texture(Sampler0, texCoord);
    if (parchment.a <= 0.0) discard;
    fragColor = vec4(parchment.rgb * GuiTint, parchment.a * Opacity);
}
