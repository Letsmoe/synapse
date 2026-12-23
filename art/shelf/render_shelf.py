"""Renders the menu's shelf scene as toon-shaded layers for the Compose app.

Run headless:
    blender -b -P art/shelf/render_shelf.py -- <drawable dir> <kotlin file>

The scene is the inside corner of a room, seen from within it. A flat two-row
shelf stands against the back wall and the same shelf against the right wall,
which runs towards the camera. Between them, in the corner, a round alcove
holds a tower of discs carrying canisters inside a hoop frame, on a base with
a controller and a console. A slab runs over both shelves and swells into a
round cap over the alcove, and a counter with joysticks stands in front of the
left shelf.

The two shelves flip around their vertical centre to page through songs, so
each is rendered on its own, cropped to its bounds:

    shelf_scene_room.png    the room's walls: behind everything
    shelf_scene_back.png    plinths, counter, alcove, tower and props
    shelf_left_back.png     left shelf frame and planks, behind its cases
    shelf_left_front.png    left shelf plank lips, over its cases
    shelf_right_back.png    the same for the right shelf
    shelf_right_front.png
    shelf_scene_front.png   top slab and cap: over everything
    <kotlin file>           where each shelf layer and each case slot sits,
                            as fractions of the full scene

Every layer is lit by the whole scene, so shadows cross layers. Where
something in shelf_scene_back stands in front of a shelf, it is cut out of
that shelf's layers.
"""

import math
import os
import sys

import bmesh
import bpy
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

SLOTS_PER_ROW = 4
ROW_COUNT = 2
CASE_WIDTH = 0.86
CASE_HEIGHT = 1.23
CASE_GAP = 0.1
CASE_SETBACK = 0.14
ROW_PITCH = 1.9
PLANK_THICKNESS = 0.26
LIP_HEIGHT = 0.13
LIP_PROTRUSION = 0.05
SHELF_DEPTH = 0.9
SIDE_THICKNESS = 0.12
SHELF_WIDTH = SLOTS_PER_ROW * CASE_WIDTH + (SLOTS_PER_ROW + 1) * CASE_GAP + 2 * SIDE_THICKNESS
SHELF_BOTTOM = -PLANK_THICKNESS
SHELF_TOP = ROW_COUNT * ROW_PITCH - PLANK_THICKNESS

# The shelves' front planes meet at the origin; the room lies towards -x and -y.
TOWER_INSET = 0.25
TOWER_CENTRE = (-TOWER_INSET, -TOWER_INSET)
TOWER_RADIUS = 1.05
ALCOVE_RADIUS = 1.3
ALCOVE_OPENING_ANGLE = math.asin(TOWER_INSET / ALCOVE_RADIUS)
# Each shelf ends where the alcove's wall reaches its front plane.
SHELF_END = TOWER_INSET + ALCOVE_RADIUS * math.cos(ALCOVE_OPENING_ANGLE)
DISC_THICKNESS = 0.14
BASE_RADIUS = 1.25
BASE_TOP = -1.1
FLOOR_HEIGHT = -2.2
CANISTER_RADIUS = 0.42
CANISTER_HEIGHT = 1.15
HOOP_RADIUS = TOWER_RADIUS + 0.04
HOOP_TURN_DEGREES = 10.0
HOOP_BAND_WIDTH = 0.22
HOOP_BAND_THICKNESS = 0.07
HOOP_CORNER_RADIUS = 0.35
HOOP_CORNER_STEPS = 10
HOOP_TOP = SHELF_TOP - 0.12

SLAB_THICKNESS = 0.45
SLAB_OVERHANG = 0.35
CAP_RADIUS = 1.45
TIER_SETBACK = 0.2
TIER_HEIGHT = 1.4
WALL_RUN = SHELF_END + SHELF_WIDTH + 0.2
COUNTER_TOP = -1.1
COUNTER_DEPTH = 1.2

CAMERA_LOCATION = (-5.31, -8.46, 0.8)
CAMERA_YAW_DEGREES = 30.0
CAMERA_LENS = 27.4
# Lifts the frame instead of tilting the camera, so verticals stay vertical.
CAMERA_SHIFT_Y = 0.073
RESOLUTION = (2560, 1440)
CROP_MARGIN_PIXELS = 12

LINE_THICKNESS_PIXELS = 5.0
LIGHT_AZIMUTH_DEGREES = 35.0
SUN_ELEVATION_DEGREES = 14.0
KEY_ELEVATION_DEGREES = 45.0
SHADOW_BAND_END = 0.1
LIGHT_BAND_START = 0.64
LIT_THRESHOLD = 0.02

INK = "#0B1416"
# Per material: the tone in shadow, on faces turned towards the light, and on faces turned fully into it.
COLORS = {
    "plank": ("#11302C", "#2F8A7D", "#B6C25F"),
    "lip": ("#2F8A7D", "#B6C25F", "#D9DE8C"),
    "slab": (INK, "#B6C25F", "#D9DE8C"),
    "shelfBack": (INK, "#2C877B", "#2C877B"),
    "shelfSide": (INK, "#11302C", "#1B4B46"),
    "tier": ("#11302C", "#76B36D", "#B6C25F"),
    "alcove": (INK, "#0E2420", "#11302C"),
    "canister": ("#2F8A7D", "#7BB06C", "#B6C25F"),
    "hoop": ("#7BB06C", "#B6C25F", "#D9DE8C"),
    "base": ("#0E2F33", "#2F8A7D", "#7BB06C"),
    "plinth": ("#0E2F33", "#256F68", "#7BB06C"),
    "controller": ("#145568", "#2F8A7D", "#7BB06C"),
    "room": ("#0C4054", "#156E73", "#1F8580"),
    "roomPanel": ("#0C4054", "#1A7A78", "#2F8A7D"),
    "roomRail": (INK, "#0C4054", "#156E73"),
}


class WallFrame:
    """Places things against one wall: by distance along its front edge, depth into the wall, and height."""

    def __init__(self, origin, along, inward):
        self.origin = origin
        self.along = along
        self.inward = inward

    def point(self, distance, depth, height):
        x = self.origin[0] + self.along[0] * distance + self.inward[0] * depth
        y = self.origin[1] + self.along[1] * distance + self.inward[1] * depth
        return (x, y, height)


# Distance runs left to right as the camera sees each wall, starting at the shelf's left edge.
LEFT_WALL = WallFrame((-SHELF_END - SHELF_WIDTH, 0.0), (1.0, 0.0), (0.0, 1.0))
RIGHT_WALL = WallFrame((0.0, -SHELF_END), (0.0, -1.0), (1.0, 0.0))


def srgb_channel_to_linear(channel):
    if channel <= 0.04045:
        return channel / 12.92
    return ((channel + 0.055) / 1.055) ** 2.4


def hex_to_linear(hex_color):
    digits = hex_color.lstrip("#")
    channels = [int(digits[index:index + 2], 16) / 255 for index in (0, 2, 4)]
    return tuple(srgb_channel_to_linear(channel) for channel in channels) + (1.0,)


# ── Scene setup ──────────────────────────────────────────────────────────────

def reset_scene():
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.engine = "BLENDER_EEVEE"
    scene.render.film_transparent = True
    scene.view_settings.view_transform = "Standard"
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.render.resolution_x, scene.render.resolution_y = RESOLUTION
    scene.render.resolution_percentage = 100
    scene.world = black_world()
    configure_freestyle(scene)


def black_world():
    """No ambient light, so a surface the sun does not reach reads as exactly unlit."""
    world = bpy.data.worlds.new("Black")
    world.node_tree.nodes["Background"].inputs["Color"].default_value = (0.0, 0.0, 0.0, 1.0)
    return world


def configure_freestyle(scene):
    scene.render.use_freestyle = True
    scene.render.line_thickness_mode = "ABSOLUTE"
    scene.render.line_thickness = LINE_THICKNESS_PIXELS
    settings = scene.view_layers[0].freestyle_settings
    settings.crease_angle = math.radians(120)
    lineset = settings.linesets[0]
    lineset.select_by_visibility = True
    lineset.select_silhouette = True
    lineset.select_border = True
    lineset.select_crease = True
    lineset.select_by_collection = True
    lineset.collection_negation = "INCLUSIVE"
    if lineset.linestyle is None:
        lineset.linestyle = bpy.data.linestyles.new("Ink")
    lineset.linestyle.color = hex_to_linear(INK)[:3]
    lineset.linestyle.thickness = LINE_THICKNESS_PIXELS


def towards_light(elevation_degrees):
    """Unit vector from the scene towards a light at the front left."""
    azimuth = math.radians(LIGHT_AZIMUTH_DEGREES)
    elevation = math.radians(elevation_degrees)
    horizontal = math.cos(elevation)
    return Vector((-math.sin(azimuth) * horizontal, -math.cos(azimuth) * horizontal, math.sin(elevation)))


def add_sun():
    """A low sun: it only decides where cast shadows fall, so they stay short bands under each plank."""
    light_travel = -towards_light(SUN_ELEVATION_DEGREES)
    rotation = light_travel.to_track_quat("-Z", "Y").to_euler()
    bpy.ops.object.light_add(type="SUN", rotation=rotation)
    sun = bpy.context.active_object.data
    sun.energy = math.pi
    sun.angle = 0.0
    sun.shadow_filter_radius = 0.0


def add_camera():
    rotation = (math.radians(90), 0.0, math.radians(-CAMERA_YAW_DEGREES))
    bpy.ops.object.camera_add(location=CAMERA_LOCATION, rotation=rotation)
    camera = bpy.context.active_object
    camera.data.lens = CAMERA_LENS
    camera.data.shift_y = CAMERA_SHIFT_Y
    bpy.context.scene.camera = camera
    return camera


# ── Toon material ────────────────────────────────────────────────────────────

MATERIALS = {}


def toon_material(name):
    """Three flat tones picked by how far a face turns towards the key light; cast shadow forces the darkest."""
    if name in MATERIALS:
        return MATERIALS[name]
    shadow, base, light = COLORS[name]
    material = bpy.data.materials.new(name)
    tree = material.node_tree
    tree.nodes.clear()
    banded = tree.nodes.new("ShaderNodeValToRGB")
    configure_bands(banded.color_ramp, shadow, base, light)
    tree.links.new(facing_key_light(tree), banded.inputs["Fac"])
    shaded = tree.nodes.new("ShaderNodeMix")
    shaded.data_type = "RGBA"
    shaded.inputs["A"].default_value = hex_to_linear(shadow)
    tree.links.new(reached_by_sun(tree), shaded.inputs["Factor"])
    tree.links.new(banded.outputs["Color"], shaded.inputs["B"])
    emission = tree.nodes.new("ShaderNodeEmission")
    output = tree.nodes.new("ShaderNodeOutputMaterial")
    tree.links.new(shaded.outputs["Result"], emission.inputs["Color"])
    tree.links.new(emission.outputs["Emission"], output.inputs["Surface"])
    MATERIALS[name] = material
    return material


def facing_key_light(tree):
    """Cosine between the surface normal and the key light, which stands higher than the shadow-casting sun."""
    geometry = tree.nodes.new("ShaderNodeNewGeometry")
    facing = tree.nodes.new("ShaderNodeVectorMath")
    facing.operation = "DOT_PRODUCT"
    facing.inputs[1].default_value = towards_light(KEY_ELEVATION_DEGREES)
    tree.links.new(geometry.outputs["Normal"], facing.inputs[0])
    return facing.outputs["Value"]


def reached_by_sun(tree):
    """1 where sunlight lands on the surface, 0 in cast shadow and on faces turned away."""
    diffuse = tree.nodes.new("ShaderNodeBsdfDiffuse")
    diffuse.inputs["Color"].default_value = (1.0, 1.0, 1.0, 1.0)
    to_rgb = tree.nodes.new("ShaderNodeShaderToRGB")
    tree.links.new(diffuse.outputs["BSDF"], to_rgb.inputs["Shader"])
    lit = tree.nodes.new("ShaderNodeMath")
    lit.operation = "GREATER_THAN"
    lit.inputs[1].default_value = LIT_THRESHOLD
    tree.links.new(to_rgb.outputs["Color"], lit.inputs[0])
    return lit.outputs["Value"]


def configure_bands(color_ramp, shadow, base, light):
    color_ramp.interpolation = "CONSTANT"
    elements = color_ramp.elements
    elements[0].position = 0.0
    elements[0].color = hex_to_linear(shadow)
    elements[1].position = SHADOW_BAND_END
    elements[1].color = hex_to_linear(base)
    highlight = elements.new(LIGHT_BAND_START)
    highlight.color = hex_to_linear(light)


# ── Primitives ───────────────────────────────────────────────────────────────

def new_collection(name):
    collection = bpy.data.collections.new(name)
    bpy.context.scene.collection.children.link(collection)
    return collection


def move_to_collection(target, collection):
    for owner in list(target.users_collection):
        owner.objects.unlink(target)
    collection.objects.link(target)


def finish(target, material_name, collection, bevel_width=0.0):
    target.data.materials.append(toon_material(material_name))
    move_to_collection(target, collection)
    if bevel_width > 0:
        bevel = target.modifiers.new("Round", "BEVEL")
        bevel.width = bevel_width
        bevel.segments = 4
        bevel.limit_method = "ANGLE"
    return target


def smooth_curved_faces(mesh):
    """Smooth shading along curves, with caps and corners kept sharp so their normals stay flat."""
    mesh.shade_smooth()
    mesh.set_sharp_from_angle(angle=math.radians(40))


def add_box(center, size, material_name, collection, bevel_width=0.0):
    bpy.ops.mesh.primitive_cube_add(size=1.0, location=center)
    box = bpy.context.active_object
    box.scale = size
    bpy.ops.object.transform_apply(scale=True)
    return finish(box, material_name, collection, bevel_width)


def add_box_between(corner, opposite_corner, material_name, collection, bevel_width=0.0):
    center = [(first + second) / 2 for first, second in zip(corner, opposite_corner)]
    size = [abs(second - first) for first, second in zip(corner, opposite_corner)]
    return add_box(center, size, material_name, collection, bevel_width)


def add_wall_box(wall, corner, opposite_corner, material_name, collection, bevel_width=0.0):
    """A box given by two (distance, depth, height) corners in a wall's frame."""
    return add_box_between(wall.point(*corner), wall.point(*opposite_corner), material_name, collection, bevel_width)


def add_cylinder(center, radius, depth, material_name, collection, rotation=(0, 0, 0), vertices=64, bevel_width=0.0):
    bpy.ops.mesh.primitive_cylinder_add(vertices=vertices, radius=radius, depth=depth, location=center, rotation=rotation)
    cylinder = bpy.context.active_object
    smooth_curved_faces(cylinder.data)
    return finish(cylinder, material_name, collection, bevel_width)


def add_upright_cylinder(axis, bottom, top, radius, material_name, collection, bevel_width=0.0):
    center = (axis[0], axis[1], (bottom + top) / 2)
    return add_cylinder(center, radius, top - bottom, material_name, collection, bevel_width=bevel_width)


def add_sphere(center, radius, material_name, collection):
    bpy.ops.mesh.primitive_uv_sphere_add(radius=radius, location=center)
    sphere = bpy.context.active_object
    sphere.data.shade_smooth()
    return finish(sphere, material_name, collection)


def add_mesh(name, vertices, faces, material_name, collection):
    mesh = bpy.data.meshes.new(name)
    mesh.from_pydata(vertices, [], faces)
    builder = bmesh.new()
    builder.from_mesh(mesh)
    bmesh.ops.recalc_face_normals(builder, faces=builder.faces)
    builder.to_mesh(mesh)
    builder.free()
    smooth_curved_faces(mesh)
    target = bpy.data.objects.new(name, mesh)
    bpy.context.scene.collection.objects.link(target)
    return finish(target, material_name, collection)


def add_prism(name, outline, bottom, top, material_name, collection):
    """A flat (x, y) outline extruded from bottom to top."""
    count = len(outline)
    vertices = [(x, y, bottom) for x, y in outline] + [(x, y, top) for x, y in outline]
    faces = [tuple(range(count)), tuple(range(count, 2 * count))]
    for index in range(count):
        following = (index + 1) % count
        faces.append((index, following, count + following, count + index))
    return add_mesh(name, vertices, faces, material_name, collection)


# ── Shelves ──────────────────────────────────────────────────────────────────

def plank_height(row_index):
    """Plank-top height of a row, bottom row first."""
    return row_index * ROW_PITCH


def build_shelf(wall, name):
    """One flat shelf against a wall. Returns (back collection, lip collection)."""
    back = new_collection(name + "Back")
    lips = new_collection(name + "Lips")
    add_wall_box(wall, (0.0, SHELF_DEPTH - 0.06, SHELF_BOTTOM), (SHELF_WIDTH, SHELF_DEPTH, SHELF_TOP), "shelfBack", back)
    for side_start in (0.0, SHELF_WIDTH - SIDE_THICKNESS):
        add_wall_box(wall, (side_start, 0.0, SHELF_BOTTOM), (side_start + SIDE_THICKNESS, SHELF_DEPTH, SHELF_TOP), "shelfSide", back)
    for row_index in range(ROW_COUNT):
        add_plank(wall, plank_height(row_index), back, lips)
    return back, lips


def add_plank(wall, top, back, lips):
    """A plank whose front shows a light lip over a darker apron; the lip also hides the cases' feet."""
    add_wall_box(wall, (SIDE_THICKNESS, 0.0, top - PLANK_THICKNESS), (SHELF_WIDTH - SIDE_THICKNESS, SHELF_DEPTH, top), "plank", back)
    add_wall_box(wall, (0.0, -LIP_PROTRUSION, top - LIP_HEIGHT), (SHELF_WIDTH, LIP_PROTRUSION, top + 0.02), "lip", lips, bevel_width=0.015)


# ── Alcove and tower ─────────────────────────────────────────────────────────

def build_tower(collection):
    """The alcove's wall, and in it round discs at the planks' heights, a canister on each and a hoop around them."""
    add_upright_cylinder(TOWER_CENTRE, FLOOR_HEIGHT, BASE_TOP, BASE_RADIUS, "base", collection, bevel_width=0.04)
    add_alcove_wall(collection)
    for row_index in range(ROW_COUNT):
        disc_top = plank_height(row_index)
        add_upright_cylinder(TOWER_CENTRE, disc_top - DISC_THICKNESS, disc_top, TOWER_RADIUS, "plank", collection)
        build_canister(collection, disc_top)
    add_hoop(collection)


def add_alcove_wall(collection):
    """A cylinder wall around the tower, open towards the room between the two shelves' ends."""
    steps = 64
    start_angle = ALCOVE_OPENING_ANGLE - math.pi / 2
    end_angle = math.pi - ALCOVE_OPENING_ANGLE
    vertices = []
    for step in range(steps + 1):
        angle = start_angle + (end_angle - start_angle) * step / steps
        x = TOWER_CENTRE[0] + ALCOVE_RADIUS * math.cos(angle)
        y = TOWER_CENTRE[1] + ALCOVE_RADIUS * math.sin(angle)
        vertices.append((x, y, BASE_TOP))
        vertices.append((x, y, SHELF_TOP))
    faces = [(2 * step, 2 * step + 2, 2 * step + 3, 2 * step + 1) for step in range(steps)]
    wall = add_mesh("AlcoveWall", vertices, faces, "alcove", collection)
    wall.modifiers.new("Thickness", "SOLIDIFY").thickness = 0.06


def build_canister(collection, bottom):
    body_top = bottom + CANISTER_HEIGHT
    add_upright_cylinder(TOWER_CENTRE, bottom, body_top, CANISTER_RADIUS, "canister", collection, bevel_width=0.1)
    add_upright_cylinder(TOWER_CENTRE, body_top, body_top + 0.09, CANISTER_RADIUS * 0.62, "canister", collection, bevel_width=0.02)
    for lug_height in (0.72, 0.9):
        lug_center = (TOWER_CENTRE[0] + CANISTER_RADIUS + 0.02, TOWER_CENTRE[1] - 0.1, bottom + lug_height)
        add_cylinder(lug_center, 0.055, 0.1, "canister", collection, rotation=(0, math.radians(90), 0), vertices=24)


def hoop_outline():
    """An upside-down U with rounded corners, as (distance along the hoop's plane, height) points."""
    straight_half = HOOP_RADIUS - HOOP_CORNER_RADIUS
    corner_height = HOOP_TOP - HOOP_CORNER_RADIUS
    quarter_turn = math.pi / 2
    points = [(-HOOP_RADIUS, BASE_TOP)]
    for step in range(HOOP_CORNER_STEPS + 1):
        angle = math.pi - quarter_turn * step / HOOP_CORNER_STEPS
        points.append((-straight_half + HOOP_CORNER_RADIUS * math.cos(angle), corner_height + HOOP_CORNER_RADIUS * math.sin(angle)))
    for step in range(HOOP_CORNER_STEPS + 1):
        angle = quarter_turn - quarter_turn * step / HOOP_CORNER_STEPS
        points.append((straight_half + HOOP_CORNER_RADIUS * math.cos(angle), corner_height + HOOP_CORNER_RADIUS * math.sin(angle)))
    points.append((HOOP_RADIUS, BASE_TOP))
    return points


def outline_normals(points):
    """Unit normals of a polyline within its own plane, one per point."""
    normals = []
    last_index = len(points) - 1
    for index in range(len(points)):
        before = points[max(index - 1, 0)]
        after = points[min(index + 1, last_index)]
        tangent = Vector((after[0] - before[0], after[1] - before[1])).normalized()
        normals.append((tangent.y, -tangent.x))
    return normals


def add_hoop(collection):
    """A flat band bent into the hoop's outline, standing in a vertical plane through the tower's axis."""
    turn = math.radians(HOOP_TURN_DEGREES)
    along = Vector((math.cos(turn), math.sin(turn), 0.0))
    across = Vector((-math.sin(turn), math.cos(turn), 0.0))
    up = Vector((0.0, 0.0, 1.0))
    axis = Vector((TOWER_CENTRE[0], TOWER_CENTRE[1], 0.0))
    outline = hoop_outline()
    corners = ((-1, -1), (1, -1), (1, 1), (-1, 1))
    vertices = []
    for (distance, height), (normal_along, normal_up) in zip(outline, outline_normals(outline)):
        centre = axis + along * distance + up * height
        normal = along * normal_along + up * normal_up
        for thickness_side, width_side in corners:
            vertices.append(centre + normal * (thickness_side * HOOP_BAND_THICKNESS / 2) + across * (width_side * HOOP_BAND_WIDTH / 2))
    add_mesh("Hoop", vertices, band_faces(len(outline)), "hoop", collection)


def band_faces(ring_count):
    """Quads joining consecutive four-vertex rings, closed with a cap at each end."""
    faces = [(0, 1, 2, 3), tuple(4 * (ring_count - 1) + corner for corner in range(4))]
    for ring in range(ring_count - 1):
        for corner in range(4):
            next_corner = (corner + 1) % 4
            faces.append((4 * ring + corner, 4 * ring + next_corner, 4 * ring + 4 + next_corner, 4 * ring + 4 + corner))
    return faces


# ── Props ────────────────────────────────────────────────────────────────────

def build_controller(collection, origin):
    """A gamepad standing on its edge, facing the room."""
    x, y, z = origin
    add_box((x, y, z + 0.3), (0.5, 0.14, 0.3), "controller", collection, bevel_width=0.05)
    for side in (-1, 1):
        add_cylinder((x + side * 0.26, y, z + 0.24), 0.2, 0.17, "controller", collection, rotation=(math.radians(90), 0, 0), bevel_width=0.03)
    for button_x in (-0.3, 0.3):
        add_cylinder((x + button_x, y - 0.1, z + 0.27), 0.07, 0.04, "canister", collection, rotation=(math.radians(90), 0, 0), vertices=24)


def build_console(collection, origin):
    x, y, z = origin
    add_box((x, y, z + 0.16), (0.8, 0.5, 0.32), "canister", collection, bevel_width=0.04)
    add_box((x, y - 0.25, z + 0.2), (0.45, 0.03, 0.05), "controller", collection)


def build_joystick(collection, origin):
    x, y, z = origin
    add_box((x, y, z + 0.1), (0.5, 0.45, 0.2), "canister", collection, bevel_width=0.03)
    add_upright_cylinder((x, y), z + 0.2, z + 0.6, 0.035, "hoop", collection)
    add_sphere((x, y, z + 0.64), 0.09, "hoop", collection)


def build_props(collection):
    build_console(collection, (TOWER_CENTRE[0] + 0.3, TOWER_CENTRE[1] - 0.55, BASE_TOP))
    build_controller(collection, (TOWER_CENTRE[0] - 0.4, TOWER_CENTRE[1] - 0.85, BASE_TOP))
    for distance_from_shelf_end in (1.0, 1.65):
        build_joystick(collection, LEFT_WALL.point(SHELF_WIDTH - distance_from_shelf_end, -0.55, COUNTER_TOP))


# ── Plinths, top, room ───────────────────────────────────────────────────────

def build_plinths(collection):
    """The block under each shelf, and a counter in front of the left one."""
    for wall in (LEFT_WALL, RIGHT_WALL):
        add_wall_box(wall, (0.0, 0.04, FLOOR_HEIGHT), (SHELF_WIDTH, SHELF_DEPTH, SHELF_BOTTOM), "plinth", collection)
    counter_end = SHELF_WIDTH - 0.5
    add_wall_box(LEFT_WALL, (-0.5, -COUNTER_DEPTH, FLOOR_HEIGHT), (counter_end, 0.04, COUNTER_TOP), "plank", collection, bevel_width=0.03)


def corner_outline(front):
    """An L running along both walls, its room-facing edges at the given depth from the shelves' front planes."""
    return [
        (-WALL_RUN, front),
        (-front, front),
        (-front, -WALL_RUN),
        (SHELF_DEPTH, -WALL_RUN),
        (SHELF_DEPTH, SHELF_DEPTH),
        (-WALL_RUN, SHELF_DEPTH),
    ]


def build_top(collection):
    """A slab over both shelves that swells into a round cap over the alcove, and a set-back tier above it."""
    slab_top = SHELF_TOP + SLAB_THICKNESS
    tier_top = slab_top + TIER_HEIGHT
    add_prism("Slab", corner_outline(-SLAB_OVERHANG), SHELF_TOP, slab_top, "slab", collection)
    add_upright_cylinder(TOWER_CENTRE, SHELF_TOP - 0.05, slab_top - 0.05, CAP_RADIUS, "slab", collection)
    add_prism("Tier", corner_outline(TIER_SETBACK), slab_top, tier_top, "tier", collection)
    add_upright_cylinder(TOWER_CENTRE, slab_top - 0.05, tier_top, TOWER_RADIUS, "tier", collection)


def build_room(collection):
    """The two walls behind the shelves, each with a pair of rails and a row of raised panels."""
    wall_face = SHELF_DEPTH + 0.15
    for wall in (LEFT_WALL, RIGHT_WALL):
        add_wall_box(wall, (-12.0, wall_face, -4.0), (WALL_RUN + SHELF_DEPTH, wall_face + 0.2, 9.0), "room", collection)
        add_room_trim(wall, wall_face, collection)


def add_room_trim(wall, wall_face, collection):
    for rail_bottom, rail_top in ((-0.5, -0.25), (2.75, 3.1)):
        add_wall_box(wall, (-12.0, wall_face - 0.1, rail_bottom), (WALL_RUN, wall_face, rail_top), "roomRail", collection)
    for panel_index in range(7):
        panel_start = -9.0 + panel_index * 2.2
        add_wall_box(wall, (panel_start, wall_face - 0.06, 0.1), (panel_start + 1.8, wall_face, 2.4), "roomPanel", collection)


# ── Rendering and projection ─────────────────────────────────────────────────

def render_layer(path, shown, cut_out, all_collections, crop=None):
    """Renders one collection. The others stay in the scene to cast shadows; those in cut_out also punch holes."""
    for collection in all_collections:
        apply_layer_role(collection, collection is shown, collection in cut_out)
    lineset = bpy.context.view_layer.freestyle_settings.linesets[0]
    lineset.collection = shown
    render = bpy.context.scene.render
    render.use_border = crop is not None
    render.use_crop_to_border = crop is not None
    if crop is not None:
        render.border_min_x, render.border_max_x = crop["left"], crop["left"] + crop["width"]
        render.border_max_y, render.border_min_y = 1 - crop["top"], 1 - crop["top"] - crop["height"]
    render.filepath = path
    bpy.ops.render.render(write_still=True)


def apply_layer_role(collection, is_shown, is_cut_out):
    layer_collection = bpy.context.view_layer.layer_collection.children[collection.name]
    layer_collection.holdout = is_cut_out
    seen_by_camera = is_shown or is_cut_out
    for member in collection.objects:
        member.visible_camera = seen_by_camera


def image_point(camera, world_point):
    projected = world_to_camera_view(bpy.context.scene, camera, Vector(world_point))
    return projected.x, 1.0 - projected.y


def bounds_fraction(camera, points, margin_pixels=0):
    """Image-space bounding box of world points, as fractions of the scene, snapped outward to whole pixels."""
    projected = [image_point(camera, point) for point in points]
    width, height = RESOLUTION
    left = math.floor(min(x for x, _ in projected) * width) - margin_pixels
    right = math.ceil(max(x for x, _ in projected) * width) + margin_pixels
    top = math.floor(min(y for _, y in projected) * height) - margin_pixels
    bottom = math.ceil(max(y for _, y in projected) * height) + margin_pixels
    return {"left": left / width, "top": top / height, "width": (right - left) / width, "height": (bottom - top) / height}


def shelf_corners(wall):
    distances = (0.0, SHELF_WIDTH)
    depths = (-LIP_PROTRUSION, SHELF_DEPTH)
    heights = (SHELF_BOTTOM, SHELF_TOP)
    return [wall.point(distance, depth, height) for distance in distances for depth in depths for height in heights]


def slot_bounds(camera, wall):
    """Case slots, bottom row last, each as the box around the projected front face of a standing case."""
    slots = []
    for row_index in reversed(range(ROW_COUNT)):
        bottom = plank_height(row_index)
        for slot_index in range(SLOTS_PER_ROW):
            start = SIDE_THICKNESS + CASE_GAP + slot_index * (CASE_WIDTH + CASE_GAP)
            corners = [wall.point(distance, CASE_SETBACK, height) for distance in (start, start + CASE_WIDTH) for height in (bottom, bottom + CASE_HEIGHT)]
            slots.append(bounds_fraction(camera, corners))
    return slots


# ── Kotlin output ────────────────────────────────────────────────────────────

def kotlin_rect(rect):
    return f"SceneRect({rect['left']:.5f}f, {rect['top']:.5f}f, {rect['width']:.5f}f, {rect['height']:.5f}f)"


def kotlin_shelf(name, bounds, slots):
    slot_lines = "\n".join(f"            {kotlin_rect(slot)}," for slot in slots)
    return f"""    ShelfSection(
        name = "{name}",
        bounds = {kotlin_rect(bounds)},
        slots = listOf(
{slot_lines}
        ),
    ),"""


def kotlin_source(shelves):
    shelf_blocks = "\n".join(kotlin_shelf(*shelf) for shelf in shelves)
    return f"""// Generated by art/shelf/render_shelf.py. Do not edit; re-run the script instead.
package com.letsmoe.synapse.ui.menu

const val SHELF_SCENE_WIDTH = {RESOLUTION[0]}
const val SHELF_SCENE_HEIGHT = {RESOLUTION[1]}
const val SLOTS_PER_SHELF = {SLOTS_PER_ROW * ROW_COUNT}

/** The two flipping shelves, left first. Rects are fractions of the whole scene; slots run top row first, left to right. */
val SHELF_SECTIONS = listOf(
{shelf_blocks}
)
"""


def script_arguments():
    usage = "usage: blender -b -P render_shelf.py -- <drawable dir> <kotlin file>"
    if "--" not in sys.argv:
        raise SystemExit(usage)
    arguments = sys.argv[sys.argv.index("--") + 1:]
    if len(arguments) != 2:
        raise SystemExit(usage)
    return arguments


def main():
    drawable_dir, kotlin_path = script_arguments()
    os.makedirs(drawable_dir, exist_ok=True)
    reset_scene()
    add_sun()
    camera = add_camera()
    room = new_collection("Room")
    scene_back = new_collection("SceneBack")
    scene_front = new_collection("SceneFront")
    build_room(room)
    build_plinths(scene_back)
    build_tower(scene_back)
    build_props(scene_back)
    build_top(scene_front)
    shelf_walls = {"left": LEFT_WALL, "right": RIGHT_WALL}
    shelves = {name: build_shelf(wall, name.capitalize()) for name, wall in shelf_walls.items()}
    all_collections = [room, scene_back, scene_front] + [layer for pair in shelves.values() for layer in pair]

    scene_layers = {"shelf_scene_room.png": room, "shelf_scene_back.png": scene_back, "shelf_scene_front.png": scene_front}
    for file_name, collection in scene_layers.items():
        render_layer(os.path.join(drawable_dir, file_name), collection, [], all_collections)
    sections = []
    for name, (back, lips) in shelves.items():
        wall = shelf_walls[name]
        bounds = bounds_fraction(camera, shelf_corners(wall), CROP_MARGIN_PIXELS)
        render_layer(os.path.join(drawable_dir, f"shelf_{name}_back.png"), back, [scene_back], all_collections, bounds)
        render_layer(os.path.join(drawable_dir, f"shelf_{name}_front.png"), lips, [scene_back], all_collections, bounds)
        sections.append((name, bounds, slot_bounds(camera, wall)))
    with open(kotlin_path, "w") as kotlin_file:
        kotlin_file.write(kotlin_source(sections))


main()
