package dev.ringworld.client.compat;

import dev.ringworld.RingWorldMod;
import net.minecraft.resources.Identifier;

import java.util.regex.Pattern;

/**
 * Format adapter only: all projection, water and handoff math stays in shared GLSL.
 */
public final class SodiumTerrainShaders {
    // Hook the decoded position, preserving camera offsets and other provider-owned arithmetic.
    private static final Pattern DECODED_POSITION = Pattern.compile("(?m)^\\h*vec3\\h+position\\h*=\\s*[^;{}#]+;");

    private static boolean isTerrainStage(Identifier name) {
        //? if colorlight {
        if (!name.getNamespace().equals("sodium") && !name.getNamespace().equals("colorlight")) return false;
        //?} else {
        /*if (!name.getNamespace().equals("sodium")) return false;
         *///?}
        String path = name.getPath();
        if (path.startsWith("shaders/")) path = path.substring("shaders/".length());
        return switch (path) {
            case "blocks/block_layer_opaque.vsh", "core/block_layer_opaque.vsh",
                 "blocks/block_layer_opaque.fsh", "core/block_layer_opaque.fsh" -> true;
            //? if colorlight {
            case "blocks/colored_terrain.vsh", "blocks/colored_terrain.fsh" -> true;
            //?}
            default -> false;
        };
    }

    public static String adapt(Identifier name, String source) {
        if (!isTerrainStage(name)) return source;
        boolean vertex = name.getPath().endsWith(".vsh");
        if (source.contains("// RingWorld terrain adapter")) return source;
        //? if colorlight {
        boolean colorlight = name.getNamespace().equals("colorlight");
        //?} else {
        /*boolean colorlight = false;
         *///?}
        if (colorlight) {
            source = source.replace("\r\n", "\n");
        }
        String direction = vertex ? "out" : "in";
        int headerOffset = colorlight ? 7 : 4;
        String header = "\n// RingWorld terrain adapter\n" + include("render_uniforms")
                + (vertex ? include("projection") : include("handoff"))
                + "layout(location = " + headerOffset + ") " + direction + " vec4 ringworldDistances;\n";
        header += "layout(location = " + (headerOffset + 1) + ") " + direction + " vec2 ringWaterUv;\n";
        if (!vertex) {
            if (colorlight) {
                header += "#ifndef OIT_ALPHA_ONLY\n#define RING_WATER_LIGHTMAP u_LightTex\n#endif\n" + include("material");
            } else {
                header += "#ifndef OIT_ALPHA_ONLY\nuniform sampler2D u_LightTex;\n#define RING_WATER_LIGHTMAP u_LightTex\n#endif\n" + include("material");
            }
        }
        if (vertex) {
            header += "#include" + " <minecraft:globals.glsl>\n";
            String cameraY = "float(CameraBlockPos.y) - CameraOffset.y";
            var position = DECODED_POSITION.matcher(source);
            if (!position.find()) throw new IllegalStateException("Missing decoded terrain position");
            int endOfPosition = position.end();
            if (position.find()) throw new IllegalStateException("Ambiguous decoded terrain position");
            source = source.substring(0, endOfPosition) + "\n" + """
                    vec3 ringworldFlat = position;
                    ringworldDistances = vec4(-1.0);
                    ringWaterUv = vec2(0.0);
                    if (RingWorldLayout.x != 0) {
                        vec3 ringworldCamera = vec3(0.0, CAMERA_Y, 0.0);
                        ringworldDistances = vec4(length(position.xz),
                                ring_handoff_distance(length(position.xz), position.y),
                                ring_water_distances(position, ringworldCamera.y));
                        ringWaterUv = (position.xz + RingWorldWaterChart.xy - vec2(0.0, RingWorldRender.x))
                                / vec2(RingWorldLayout.yz);
                        position = ring_project_position(position + ringworldCamera, ringworldCamera);
                    }
                    """.replace("CAMERA_Y", cameraY) + source.substring(endOfPosition);
            source = replaceOnce(source, "v_FragDistance = getFragDistance(position);", """
                    v_FragDistance = getFragDistance(position);
                    if (RingWorldLayout.x != 0) {
                        v_FragDistance = 1.02 * max(v_FragDistance, getFragDistance(ringworldFlat));
                    }
                    """);
        } else {
            String replacement1 = colorlight ? "    }\n    #endif\n" : "    }\n#endif\n";
            source = replaceOnce(source, replacement1, """
                        }
                    #endif
                    color = ring_material_coverage(color, v_Color, v_TexCoord,
                            ringworldDistances.x, ringworldDistances.y, ringworldDistances.zw);
                    """);
            source = replaceOnce(source, "vec4 calculateFinalColor(vec4 color) {", """
                    vec4 calculateFinalColor(vec4 color) {
                        if (RingWorldLayout.x != 0 && ringworldDistances.x >= 0.0) {
                            color = ring_material_atmosphere(color, ringworldDistances.x, u_FogColor.rgb);
                            color = _linearFog(color, v_FragDistance, u_FogColor,
                                    u_EnvironmentFog, vec2(1.0e20, 1.0e21), 1.0);
                    #ifdef OIT_ACCUMULATE
                            color = sampleColorForAccumulation(color);
                    #endif
                            return color;
                        }
                    """);
        }
        // Definitions must precede calculateFinalColor as well as main, while
        // the renderer's own includes retain their normal preprocessing order.
        var imports = Pattern.compile("(?m)^#(?:import|moj_import|include) .*\\R").matcher(source);
        if (colorlight) {
            imports = Pattern.compile(vertex ? "uniform sampler2D u_LightTex; // The light map texture sampler\n#endif" : "#include <colorlight:colorlight_data.glsl>\n#endif").matcher(source);
        }
        int end = -1;
        while (imports.find()) end = imports.end();
        if (end < 0) {
            RingWorldMod.LOGGER.info("Source:\n{}", source);
            throw new IllegalStateException("Missing Sodium shader imports");
        }
        RingWorldMod.LOGGER.info("RingWorld shared terrain contract applied to Sodium shader {}", name);
        return source.substring(0, end) + header + source.substring(end);
    }

    private static String include(String name) {
        return "#include <" + RingWorldMod.MOD_ID + ":" + name + ".glsl>\n";
    }

    private static String replaceOnce(String source, String target, String replacement) {
        int at = source.indexOf(target);
        if (at < 0 || source.indexOf(target, at + target.length()) >= 0) {
            throw new IllegalStateException("Unsupported Sodium terrain shader contract: " + target);
        }
        return source.substring(0, at) + replacement + source.substring(at + target.length());
    }
}
