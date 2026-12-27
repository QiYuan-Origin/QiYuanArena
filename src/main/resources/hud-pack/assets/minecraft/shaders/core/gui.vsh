#version 330
layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat; vec4 ColorModulator; vec3 ModelOffset; mat4 TextureMat;
};
layout(std140) uniform Projection { mat4 ProjMat; };
in vec3 Position;
in vec4 Color;
out vec4 vertexColor;
noperspective out vec4 arenaRect;
flat out vec2 arenaSize;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vertexColor = Color;
    // ColoredRectangleRenderState emits (x0,y0),(x0,y1),(x1,y1),(x1,y0).
    int corner = gl_VertexID & 3;
    arenaRect = vec4(Position.xy, corner >= 2 ? 1.0 : 0.0,
                     corner == 1 || corner == 2 ? 1.0 : 0.0);
    arenaSize = ceil(abs(2.0 / vec2(ProjMat[0][0], ProjMat[1][1])) - 0.0001);
}
