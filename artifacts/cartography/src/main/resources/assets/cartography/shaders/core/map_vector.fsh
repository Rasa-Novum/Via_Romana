#version 150
in vec2 texCoord0;
in vec4 vertexColor;
out vec4 fragColor;
#moj_import "map_vector_body.glsl"
void main() {
    float coverage = vectorCoverage(texCoord0);
    if (coverage <= 0.0) discard;
    fragColor = vec4(vertexColor.rgb, vertexColor.a * coverage);
}
