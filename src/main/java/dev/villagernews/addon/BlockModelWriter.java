package dev.villagernews.addon;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.villagernews.block.BedrockBlockDef;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.ImageIO;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Writes Java block models and blockstates for the add-on's blocks. Every combination of
 * a block's states resolves to a Bedrock geometry, materials and transformation; each
 * distinct result becomes one Java model, with Bedrock cubes turned into model elements
 * (Java models take any rotation on all three axes, so nothing needs approximating).
 */
final class BlockModelWriter {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String NS = AddonImporter.NS;
    private static final String FULL_BLOCK = "minecraft:geometry.full_block";
    private static final String[] FACES = {"north", "south", "east", "west", "up", "down"};

    private final Path assets;
    private final JsonObject geometries;
    private final JsonObject terrain;
    private final Map<String, JsonObject> flipbooks = new HashMap<>();
    private final Map<String, String> textures = new HashMap<>();
    private int models;

    BlockModelWriter(Path assets, JsonObject geometries, JsonElement terrain, JsonElement flipbook) {
        this.assets = assets;
        this.geometries = geometries;
        this.terrain = terrain != null && terrain.isJsonObject() && terrain.getAsJsonObject().has("texture_data")
                ? terrain.getAsJsonObject().getAsJsonObject("texture_data") : new JsonObject();
        if (flipbook != null && flipbook.isJsonArray()) {
            for (JsonElement f : flipbook.getAsJsonArray()) {
                JsonObject o = f.getAsJsonObject();
                if (o.has("atlas_tile")) flipbooks.put(o.get("atlas_tile").getAsString(), o);
            }
        }
    }

    int write(JsonObject blocks) throws IOException {
        for (Map.Entry<String, JsonElement> e : blocks.entrySet()) {
            BedrockBlockDef def;
            try {
                def = new BedrockBlockDef(e.getKey(), e.getValue().getAsJsonObject());
            } catch (RuntimeException ex) {
                continue;
            }
            if (!def.path.matches("[a-z0-9_./-]+")) continue;
            writeBlock(def);
        }
        return models;
    }

    private void writeBlock(BedrockBlockDef def) throws IOException {
        Map<String, String> modelByContent = new HashMap<>();
        JsonObject variants = new JsonObject();
        for (Map<String, String> combo : def.combinations()) {
            JsonObject model = model(def, combo);
            String content = GSON.toJson(model);
            String name = modelByContent.get(content);
            if (name == null) {
                name = def.path + "_" + modelByContent.size();
                modelByContent.put(content, name);
                Path file = assets.resolve("models/block/" + name + ".json");
                Files.createDirectories(file.getParent());
                Files.writeString(file, content, StandardCharsets.UTF_8);
                models++;
            }
            StringBuilder key = new StringBuilder();
            for (Map.Entry<String, String> s : combo.entrySet()) {
                if (!key.isEmpty()) key.append(',');
                key.append(s.getKey()).append('=').append(s.getValue());
            }
            JsonObject v = new JsonObject();
            v.addProperty("model", NS + ":block/" + name);
            variants.add(key.toString(), v);
        }
        JsonObject state = new JsonObject();
        state.add("variants", variants);
        Path file = assets.resolve("blockstates/" + def.path + ".json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, GSON.toJson(state), StandardCharsets.UTF_8);
    }

    // One model

    private JsonObject model(BedrockBlockDef def, Map<String, String> combo) throws IOException {
        JsonObject c = def.components(combo);
        JsonElement geo = c.get("minecraft:geometry");
        String geoId = geo == null ? FULL_BLOCK : geo.isJsonObject() ? geo.getAsJsonObject().get("identifier").getAsString() : geo.getAsString();
        JsonObject visibility = geo != null && geo.isJsonObject() && geo.getAsJsonObject().has("bone_visibility")
                ? geo.getAsJsonObject().getAsJsonObject("bone_visibility") : new JsonObject();
        JsonObject materials = c.has("minecraft:material_instances") ? c.getAsJsonObject("minecraft:material_instances") : new JsonObject();
        Matrix4f transform = BedrockBlockDef.transformation(c);

        JsonObject model = new JsonObject();
        JsonObject texVars = new JsonObject();
        boolean ao = true;
        boolean shade = true;
        boolean doubleSided = false;
        for (Map.Entry<String, JsonElement> m : materials.entrySet()) {
            JsonObject mat = material(materials, m.getKey());
            if (mat == null || !mat.has("texture")) continue;
            String tex = texture(mat.get("texture").getAsString());
            if (tex != null) texVars.addProperty(var(m.getKey()), tex);
            if (mat.has("ambient_occlusion") && !truthy(mat.get("ambient_occlusion"))) ao = false;
            if (mat.has("face_dimming") && !truthy(mat.get("face_dimming"))) shade = false;
            String method = mat.has("render_method") ? mat.get("render_method").getAsString() : "opaque";
            if (method.equals("alpha_test") || method.equals("blend") || method.equals("double_sided")) doubleSided = true;
        }
        String particle = null;
        if (c.has("minecraft:destruction_particles") && c.getAsJsonObject("minecraft:destruction_particles").has("texture")) {
            particle = texture(c.getAsJsonObject("minecraft:destruction_particles").get("texture").getAsString());
        }
        if (particle == null && texVars.has("all")) particle = texVars.get("all").getAsString();
        if (particle == null && !texVars.isEmpty()) particle = texVars.entrySet().iterator().next().getValue().getAsString();
        if (particle != null) texVars.addProperty("particle", particle);
        model.add("textures", texVars);
        if (!ao) model.addProperty("ambientocclusion", false);

        JsonArray elements = new JsonArray();
        if (FULL_BLOCK.equals(geoId)) {
            elements.add(fullBlock(materials, transform, shade));
        } else {
            JsonObject g = geometries.getAsJsonObject(geoId);
            if (g != null) convert(def, combo, g, visibility, materials, transform, shade, doubleSided, elements);
        }
        model.add("elements", elements);
        return model;
    }

    private static boolean truthy(JsonElement e) {
        return e.isJsonPrimitive() && (e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : e.getAsDouble() != 0);
    }

    /** A material instance, following Bedrock's references from one instance name to another. */
    private static JsonObject material(JsonObject materials, String name) {
        JsonElement m = materials.get(name);
        for (int i = 0; i < 8 && m != null && m.isJsonPrimitive(); i++) m = materials.get(m.getAsString());
        if (m == null && !"*".equals(name)) return material(materials, "*");
        return m != null && m.isJsonObject() ? m.getAsJsonObject() : null;
    }

    private static String var(String instance) {
        return "*".equals(instance) ? "all" : "m_" + instance.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
    }

    /** The texture variable a face uses: its own material instance, its side's, or the default. */
    private static String faceVar(JsonObject materials, String face, JsonObject faceJson) {
        if (faceJson != null && faceJson.has("material_instance")) {
            String m = faceJson.get("material_instance").getAsString();
            if (materials.has(m)) return "#" + var(m);
        }
        if (materials.has(face)) return "#" + var(face);
        return "#all";
    }

    private JsonObject fullBlock(JsonObject materials, Matrix4f transform, boolean shade) {
        JsonObject el = new JsonObject();
        el.add("from", arr(0, 0, 0));
        el.add("to", arr(16, 16, 16));
        if (!shade) el.addProperty("shade", false);
        JsonObject faces = new JsonObject();
        for (String f : FACES) {
            JsonObject face = new JsonObject();
            face.add("uv", arr(0, 0, 16, 16));
            face.addProperty("texture", faceVar(materials, f, null));
            face.addProperty("cullface", f);
            faces.add(f, face);
        }
        el.add("faces", faces);
        if (!isIdentity(transform)) applyTransform(el, transform, new Vector3f(8, 8, 8));
        return el;
    }

    // Bedrock geometry to elements

    private void convert(BedrockBlockDef def, Map<String, String> combo, JsonObject geo, JsonObject visibility,
                         JsonObject materials, Matrix4f blockTransform, boolean shade, boolean doubleSided, JsonArray out) {
        JsonObject desc = geo.getAsJsonObject("description");
        float texW = desc != null && desc.has("texture_width") ? desc.get("texture_width").getAsFloat() : 16;
        float texH = desc != null && desc.has("texture_height") ? desc.get("texture_height").getAsFloat() : 16;
        Map<String, JsonObject> bones = new LinkedHashMap<>();
        if (geo.has("bones")) {
            for (JsonElement b : geo.getAsJsonArray("bones")) bones.put(b.getAsJsonObject().get("name").getAsString(), b.getAsJsonObject());
        }
        Map<String, Matrix4f> matrices = new HashMap<>();
        for (JsonObject bone : bones.values()) {
            String name = bone.get("name").getAsString();
            if (!visible(def, combo, bones, visibility, name)) continue;
            Matrix4f boneMatrix = boneMatrix(bones, matrices, name);
            if (!bone.has("cubes")) continue;
            for (JsonElement ce : bone.getAsJsonArray("cubes")) {
                JsonObject cube = ce.getAsJsonObject();
                JsonObject el = cube(cube, materials, texW, texH, shade, doubleSided);
                if (el == null) continue;
                Matrix4f m = new Matrix4f(blockTransform).mul(boneMatrix);
                if (cube.has("rotation")) {
                    float[] from = vec(el.getAsJsonArray("from"));
                    float[] to = vec(el.getAsJsonArray("to"));
                    Vector3f pivot = cube.has("pivot") ? javaPoint(vec(cube.getAsJsonArray("pivot")))
                            : new Vector3f((from[0] + to[0]) / 2, (from[1] + to[1]) / 2, (from[2] + to[2]) / 2);
                    m.mul(rotation(pivot, vec(cube.getAsJsonArray("rotation"))));
                }
                if (!isIdentity(m)) {
                    float[] from = vec(el.getAsJsonArray("from"));
                    float[] to = vec(el.getAsJsonArray("to"));
                    applyTransform(el, m, new Vector3f((from[0] + to[0]) / 2, (from[1] + to[1]) / 2, (from[2] + to[2]) / 2));
                }
                clamp(el);
                out.add(el);
            }
        }
    }

    /**
     * Java models must stay within -16..32 pixels. A few add-on parts (the giant bows) reach
     * a little further; those boxes are cut back to the limit.
     */
    private static void clamp(JsonObject el) {
        float[] from = vec(el.getAsJsonArray("from"));
        float[] to = vec(el.getAsJsonArray("to"));
        boolean changed = false;
        for (int a = 0; a < 3; a++) {
            float f = Math.clamp(from[a], -16, 32);
            float t = Math.clamp(to[a], -16, 32);
            changed |= f != from[a] || t != to[a];
            from[a] = f;
            to[a] = t;
        }
        if (!changed) return;
        el.add("from", arr(from[0], from[1], from[2]));
        el.add("to", arr(to[0], to[1], to[2]));
        if (el.has("rotation")) {
            JsonObject rot = el.getAsJsonObject("rotation");
            float[] o = vec(rot.getAsJsonArray("origin"));
            rot.add("origin", arr(Math.clamp(o[0], -16, 32), Math.clamp(o[1], -16, 32), Math.clamp(o[2], -16, 32)));
        }
    }

    private static boolean visible(BedrockBlockDef def, Map<String, String> combo, Map<String, JsonObject> bones,
                                   JsonObject visibility, String name) {
        for (String n = name; n != null; ) {
            if (visibility.has(n) && !def.test(visibility.get(n), combo)) return false;
            JsonObject b = bones.get(n);
            n = b != null && b.has("parent") ? b.get("parent").getAsString() : null;
        }
        return true;
    }

    private static Matrix4f boneMatrix(Map<String, JsonObject> bones, Map<String, Matrix4f> cache, String name) {
        Matrix4f cached = cache.get(name);
        if (cached != null) return cached;
        JsonObject bone = bones.get(name);
        Matrix4f m = bone != null && bone.has("parent") && bones.containsKey(bone.get("parent").getAsString())
                ? new Matrix4f(boneMatrix(bones, cache, bone.get("parent").getAsString())) : new Matrix4f();
        if (bone != null && bone.has("rotation")) {
            float[] pivot = bone.has("pivot") ? vec(bone.getAsJsonArray("pivot")) : new float[3];
            m.mul(rotation(javaPoint(pivot), vec(bone.getAsJsonArray("rotation"))));
        }
        cache.put(name, m);
        return m;
    }

    /** A Bedrock point in Java block pixels: x is mirrored, and the block's origin moves to its corner. */
    private static Vector3f javaPoint(float[] p) {
        return new Vector3f(8 - p[0], p[1], p[2] + 8);
    }

    /** A Bedrock rotation (degrees) about a Java-space pivot; X and Y turn the other way after the mirror. */
    private static Matrix4f rotation(Vector3f pivot, float[] deg) {
        return new Matrix4f().translate(pivot)
                .rotateZ((float) Math.toRadians(deg[2]))
                .rotateY((float) Math.toRadians(-deg[1]))
                .rotateX((float) Math.toRadians(-deg[0]))
                .translate(-pivot.x, -pivot.y, -pivot.z);
    }

    private static boolean isIdentity(Matrix4f m) {
        return m.equals(new Matrix4f(), 1e-5f);
    }

    /**
     * Places an element under a transform: the box moves so its center lands where the
     * transform puts it, and the turn becomes the element's own Euler rotation about that center.
     */
    private static void applyTransform(JsonObject el, Matrix4f m, Vector3f center) {
        Matrix3f r = new Matrix3f();
        m.get3x3(r);
        // Take any scale out of the rotation and apply it to the box size.
        Vector3f scale = new Vector3f();
        m.getScale(scale);
        r.scale(1 / scale.x, 1 / scale.y, 1 / scale.z);
        Vector3f moved = m.transformPosition(new Vector3f(center));
        float[] from = vec(el.getAsJsonArray("from"));
        float[] to = vec(el.getAsJsonArray("to"));
        float[] half = {(to[0] - from[0]) / 2 * scale.x, (to[1] - from[1]) / 2 * scale.y, (to[2] - from[2]) / 2 * scale.z};
        el.add("from", arr(moved.x - half[0], moved.y - half[1], moved.z - half[2]));
        el.add("to", arr(moved.x + half[0], moved.y + half[1], moved.z + half[2]));
        // r = Rz * Ry * Rx, which is what Java's {"x","y","z"} rotation builds.
        double y = Math.asin(Math.clamp(-r.m02(), -1, 1));
        double x;
        double z;
        if (Math.abs(Math.cos(y)) > 1e-6) {
            x = Math.atan2(r.m12(), r.m22());
            z = Math.atan2(r.m01(), r.m00());
        } else {
            x = Math.atan2(-r.m21(), r.m11());
            z = 0;
        }
        float dx = round((float) Math.toDegrees(x));
        float dy = round((float) Math.toDegrees(y));
        float dz = round((float) Math.toDegrees(z));
        if (dx == 0 && dy == 0 && dz == 0) return;
        JsonObject rot = new JsonObject();
        rot.add("origin", arr(moved.x, moved.y, moved.z));
        rot.addProperty("x", dx);
        rot.addProperty("y", dy);
        rot.addProperty("z", dz);
        el.add("rotation", rot);
    }

    private static float round(float f) {
        float r = Math.round(f * 1000) / 1000f;
        return r == -0f ? 0f : r;
    }

    /** One cube as a Java element, before any rotation; null if it has no faces to draw. */
    private JsonObject cube(JsonObject cube, JsonObject materials, float texW, float texH, boolean shade, boolean doubleSided) {
        float[] origin = vec(cube.getAsJsonArray("origin"));
        float[] size = vec(cube.getAsJsonArray("size"));
        float inflate = cube.has("inflate") ? cube.get("inflate").getAsFloat() : 0;
        float[] from = {8 - (origin[0] + size[0]) - inflate, origin[1] - inflate, origin[2] + 8 - inflate};
        float[] to = {from[0] + size[0] + 2 * inflate, from[1] + size[1] + 2 * inflate, from[2] + size[2] + 2 * inflate};
        JsonObject el = new JsonObject();
        el.add("from", arr(from[0], from[1], from[2]));
        el.add("to", arr(to[0], to[1], to[2]));
        if (!shade) el.addProperty("shade", false);

        Map<String, float[]> uvs = new LinkedHashMap<>();
        Map<String, JsonObject> faceJson = new HashMap<>();
        JsonElement uv = cube.get("uv");
        if (uv != null && uv.isJsonObject()) {
            for (String f : FACES) {
                JsonObject fo = uv.getAsJsonObject().getAsJsonObject(f);
                if (fo == null || !fo.has("uv")) continue;
                float[] u = vec(fo.getAsJsonArray("uv"));
                float[] s = fo.has("uv_size") ? vec(fo.getAsJsonArray("uv_size")) : new float[] {size(f, size)[0], size(f, size)[1]};
                uvs.put(f, f.equals("up") || f.equals("down")
                        ? new float[] {u[0] + s[0], u[1] + s[1], u[0], u[1]}
                        : new float[] {u[0], u[1], u[0] + s[0], u[1] + s[1]});
                faceJson.put(f, fo);
            }
        } else if (uv != null && uv.isJsonArray()) {
            float[] u = vec(uv.getAsJsonArray());
            float sx = size[0], sy = size[1], sz = size[2];
            uvs.put("north", new float[] {u[0] + sz, u[1] + sz, u[0] + sz + sx, u[1] + sz + sy});
            uvs.put("east", new float[] {u[0], u[1] + sz, u[0] + sz, u[1] + sz + sy});
            uvs.put("south", new float[] {u[0] + 2 * sz + sx, u[1] + sz, u[0] + 2 * sz + 2 * sx, u[1] + sz + sy});
            uvs.put("west", new float[] {u[0] + sz + sx, u[1] + sz, u[0] + 2 * sz + sx, u[1] + sz + sy});
            uvs.put("up", new float[] {u[0] + sz + sx, u[1] + sz, u[0] + sz, u[1]});
            uvs.put("down", new float[] {u[0] + 2 * sz + sx, u[1], u[0] + sz + sx, u[1] + sz});
            if (cube.has("mirror") && cube.get("mirror").getAsBoolean()) {
                float[] east = uvs.get("east");
                uvs.put("east", uvs.get("west"));
                uvs.put("west", east);
                for (float[] f : uvs.values()) {
                    float t = f[0];
                    f[0] = f[2];
                    f[2] = t;
                }
            }
        } else {
            return null;
        }

        JsonObject faces = new JsonObject();
        for (Map.Entry<String, float[]> f : uvs.entrySet()) {
            float[] dims = size(f.getKey(), size);
            if (dims[0] == 0 || dims[1] == 0) continue;
            float[] u = f.getValue();
            JsonObject face = new JsonObject();
            face.add("uv", arr(u[0] * 16 / texW, u[1] * 16 / texH, u[2] * 16 / texW, u[3] * 16 / texH));
            JsonObject fo = faceJson.get(f.getKey());
            face.addProperty("texture", faceVar(materials, f.getKey(), fo));
            if (fo != null && fo.has("uv_rotation")) face.addProperty("rotation", Math.floorMod(fo.get("uv_rotation").getAsInt(), 360));
            faces.add(f.getKey(), face);
        }
        // Bedrock draws both sides of see-through materials; Java faces have one, so flat
        // planes get the missing side.
        if (doubleSided) {
            String[][] pairs = {{"north", "south"}, {"east", "west"}, {"up", "down"}};
            int[] axis = {2, 0, 1};
            for (int i = 0; i < 3; i++) {
                if (size[axis[i]] != 0) continue;
                for (int k = 0; k < 2; k++) {
                    String have = pairs[i][k];
                    String missing = pairs[i][1 - k];
                    if (faces.has(have) && !faces.has(missing)) {
                        JsonObject copy = faces.getAsJsonObject(have).deepCopy();
                        float[] u = vec(copy.getAsJsonArray("uv"));
                        if (i == 2) copy.add("uv", arr(u[0], u[3], u[2], u[1]));
                        else copy.add("uv", arr(u[2], u[1], u[0], u[3]));
                        faces.add(missing, copy);
                    }
                }
            }
        }
        if (faces.isEmpty()) return null;
        el.add("faces", faces);
        return el;
    }

    /** The width and height a face covers on the cube. */
    private static float[] size(String face, float[] s) {
        return switch (face) {
            case "north", "south" -> new float[] {s[0], s[1]};
            case "east", "west" -> new float[] {s[2], s[1]};
            default -> new float[] {s[0], s[2]};
        };
    }

    // Textures

    /** Copies a terrain texture into the block atlas folder; returns its model reference. */
    private String texture(String key) throws IOException {
        String cached = textures.get(key);
        if (cached != null) return cached;
        String name = key.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        Path dst = assets.resolve("textures/block/" + name + ".png");
        Files.createDirectories(dst.getParent());
        JsonObject flip = flipbooks.get(key);
        boolean ok;
        if (flip != null) {
            ok = writeFlipbook(flip, dst);
        } else {
            String path = terrainPath(key);
            Path src = path == null ? null : assets.resolve(path.toLowerCase(Locale.ROOT) + ".png");
            ok = src != null && Files.exists(src);
            if (ok) Files.copy(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        String ref = ok ? NS + ":block/" + name : null;
        textures.put(key, ref);
        return ref;
    }

    private String terrainPath(String key) {
        JsonElement t = terrain.get(key);
        if (t == null) return null;
        JsonElement tex = t.isJsonObject() ? t.getAsJsonObject().get("textures") : t;
        for (int i = 0; i < 4 && tex != null && !tex.isJsonPrimitive(); i++) {
            if (tex.isJsonArray()) tex = tex.getAsJsonArray().isEmpty() ? null : tex.getAsJsonArray().get(0);
            else if (tex.isJsonObject()) tex = tex.getAsJsonObject().get("path");
        }
        return tex == null ? null : tex.getAsString();
    }

    /** A Bedrock flipbook as a Java animated texture: the chosen square frames, stacked, with timing. */
    private boolean writeFlipbook(JsonObject flip, Path dst) throws IOException {
        Path src = assets.resolve(flip.get("flipbook_texture").getAsString().toLowerCase(Locale.ROOT) + ".png");
        if (!Files.exists(src)) return false;
        BufferedImage img = ImageIO.read(src.toFile());
        int w = img.getWidth();
        int count = Math.max(1, img.getHeight() / w);
        List<Integer> frames = new ArrayList<>();
        if (flip.has("frames")) for (JsonElement f : flip.getAsJsonArray("frames")) frames.add(f.getAsInt());
        else for (int i = 0; i < count; i++) frames.add(i);
        BufferedImage out = new BufferedImage(w, w * frames.size(), BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < frames.size(); i++) {
            int f = Math.floorMod(frames.get(i), count);
            out.getGraphics().drawImage(img.getSubimage(0, f * w, w, w), 0, i * w, null);
        }
        ImageIO.write(out, "png", dst.toFile());
        JsonObject anim = new JsonObject();
        anim.addProperty("frametime", flip.has("ticks_per_frame") ? flip.get("ticks_per_frame").getAsInt() : 1);
        if (flip.has("blend_frames") && flip.get("blend_frames").getAsBoolean()) anim.addProperty("interpolate", true);
        JsonObject meta = new JsonObject();
        meta.add("animation", anim);
        Files.writeString(dst.resolveSibling(dst.getFileName() + ".mcmeta"), GSON.toJson(meta), StandardCharsets.UTF_8);
        return true;
    }

    // JSON helpers

    private static float[] vec(JsonArray a) {
        float[] out = new float[a.size()];
        for (int i = 0; i < a.size(); i++) out[i] = a.get(i).getAsFloat();
        return out;
    }

    private static JsonArray arr(float... v) {
        JsonArray a = new JsonArray();
        for (float f : v) a.add(round(f));
        return a;
    }
}
