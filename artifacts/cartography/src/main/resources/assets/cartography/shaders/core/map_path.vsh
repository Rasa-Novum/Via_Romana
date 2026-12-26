#version 150
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform vec2 ViewSize;
out vec2 linePosition;
flat out float halfLength;
flat out vec4 dashData;
void main() {
    gl_Position = vec4(Position.x / ViewSize.x * 2.0 - 1.0,
                       1.0 - Position.y / ViewSize.y * 2.0, 0.0, 1.0);
    linePosition = UV0;
    halfLength = Position.z;
    dashData = Color;
}
