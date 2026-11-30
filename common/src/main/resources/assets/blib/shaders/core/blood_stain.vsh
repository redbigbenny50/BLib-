#version 150

#moj_import <light.glsl>
#moj_import <fog.glsl>

// BLib advanced blood: a stain lying on a block face.
// UV1 = (tick its spread began, relative to when this buffer was built; ramp length in ticks, negative = steady,
// positive = easing out, 0 = not ramping). Normal = (spread level at the start, spread level at the end, wetness);
// a negative end level means the sprite does not spread at all.

in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform sampler2D Sampler2;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform int FogShape;
uniform float BuiltAgo;

out float vertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;
out float spreadLevel;
out float wetness;

void main() {
    vec4 viewPos = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * viewPos;

    vertexDistance = fog_distance(transpose(mat3(ModelViewMat)) * viewPos.xyz, FogShape);
    vertexColor = Color * minecraft_sample_lightmap(Sampler2, UV2);
    texCoord0 = UV0;

    float rampLength = float(UV1.y);
    float progress = 1.0;
    if (rampLength != 0.0) {
        progress = clamp((BuiltAgo - float(UV1.x)) / abs(rampLength), 0.0, 1.0);
        if (rampLength > 0.0) {
            progress = 1.0 - (1.0 - progress) * (1.0 - progress);
        }
    }

    spreadLevel = Normal.y < 0.0 ? -1.0 : mix(Normal.x, Normal.y, progress);
    wetness = Normal.z;
}
