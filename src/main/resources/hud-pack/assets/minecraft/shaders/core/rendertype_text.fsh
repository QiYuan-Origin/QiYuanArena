#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>

uniform sampler2D Sampler0;

in float sphericalVertexDistance;
in float cylindricalVertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;

out vec4 fragColor;

void main() {
    vec4 ink = texture(Sampler0, texCoord0);
    vec2 atlas = vec2(textureSize(Sampler0, 0));
    vec2 footprint = fwidth(texCoord0) * atlas;
    // Only the supplied white Arena artwork uses this RGB tag in the glyph atlas.
    // Keep the default text pipeline, including button shadows, for every other glyph.
    if (all(equal(atlas, vec2(256.0))) &&
        all(lessThan(abs(ink.rgb * 255.0 - vec3(248.0, 251.0, 254.0)), vec3(0.5)))) {
        // The game's translated pause title also submits a dark, offset copy.
        if (vertexColor.r < 0.5) discard;
        // Each UI pixel holds 6x6 source samples. Average at the actual GUI scale.
        int side = clamp(int(round(footprint.x)), 1, 6);
        ivec2 first = ivec2(floor(texCoord0 * atlas - vec2(float(side) * 0.5) + 0.5));
        float coverage = 0.0;
        for (int y = 0; y < side; ++y)
            for (int x = 0; x < side; ++x)
                coverage += texelFetch(Sampler0, clamp(first + ivec2(x, y), ivec2(0), ivec2(atlas) - 1), 0).a;
        coverage /= float(side * side);
        if (coverage <= 0.0) discard;
        fragColor = vec4(1.0, 1.0, 1.0, coverage) * vertexColor * ColorModulator;
        return;
    }
    vec4 color = ink * vertexColor * ColorModulator;
    if (color.a < 0.1) {
        discard;
    }
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance, FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
