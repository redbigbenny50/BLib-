#version 150

#moj_import <fog.glsl>

// BLib advanced blood. The sheet stores, per texel: red = shade (x1.6 gives the blood's own colour at 0.625, so a
// highlight can go brighter than it), green = when a spreading stain reaches it (0 = first, 1 = last), blue = shade
// plus the shine fresh blood has, alpha = coverage.

uniform sampler2D Sampler0;

uniform vec4 ColorModulator;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform float Spread;

in float vertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;
in float spreadLevel;
in float wetness;

out vec4 fragColor;

void main() {
    vec4 texel = texture(Sampler0, texCoord0);

    if (texel.a < 0.004) {
        discard;
    }

    float shade = texel.r;
    float edge = 1.0;

    if (spreadLevel >= 0.0) {
        // How many texels this one lies inside the spreading front.
        float inside = (spreadLevel - texel.g) * Spread;

        if (inside < 0.0) {
            discard;
        }

        // The front itself is a darker one-texel rim, like the dried edge of a spreading pool.
        if (inside < 1.0) {
            edge = 0.82;
        }
    }

    float shine = max(texel.b - texel.r, 0.0) * wetness;
    vec3 rgb = vertexColor.rgb * (shade + shine) * 1.6 * edge;
    vec4 color = vec4(rgb, vertexColor.a * texel.a) * ColorModulator;

    if (color.a < 0.004) {
        discard;
    }

    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
