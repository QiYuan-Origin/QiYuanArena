#version 330
layout(std140) uniform DynamicTransforms {
    mat4 ModelViewMat; vec4 ColorModulator; vec3 ModelOffset; mat4 TextureMat;
};
in vec4 vertexColor;
noperspective in vec4 arenaRect;
flat in vec2 arenaSize;
out vec4 fragColor;

void main() {
    // Derivatives recover the same two corners on both triangles, at every GUI scale.
    vec4 dx = dFdx(arenaRect);
    vec4 dy = dFdy(arenaRect);
    vec2 span = vec2(abs(dx.z)>0.000001 ? dx.x/dx.z : 0.0,
                     abs(dy.w)>0.000001 ? dy.y/dy.w : 0.0);
    vec2 a = round(arenaRect.xy - span * arenaRect.zw);
    vec2 b = round(arenaRect.xy + span * (1.0 - arenaRect.zw));
    float top = min(a.y,b.y);
    float bottom = max(a.y,b.y);
    float height = bottom-top;
    float middle = floor(arenaSize.y * 0.5);
    float rows = (height-1.0)/9.0;
    // In 1.21.11 each subtitle is a 10px rectangle even when it overlaps the sidebar.
    bool subtitle = height == 10.0 && bottom <= arenaSize.y-30.0
                 && mod(arenaSize.y-30.0-bottom,10.0) == 0.0;
    bool body = rows >= 1.0 && rows <= 15.0 && rows == floor(rows)
             && bottom == middle + 3.0 * rows;
    bool header = height == 9.0 && bottom <= middle-1.0 && bottom >= middle-91.0
               && mod(middle-1.0-bottom,6.0) == 0.0;
    if (vertexColor.a == 0.0 || (!subtitle && (body || header)
            && all(lessThan(vertexColor.rgb,vec3(0.001)))
            && max(a.x,b.x) == arenaSize.x-1.0)) discard;
    fragColor = vertexColor * ColorModulator;
}
