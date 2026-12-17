// Android adaptation (#1167): the part of Acrobat's 3D JavaScript API that sets up a 3D
// annotation's view (JavaScript for Acrobat 3D Annotations API Reference): Vector3, Color,
// scene.cameras, scene.background, scene.lightScheme, scene.renderMode, scene.nodes and
// runtime.setView, XML metadata and first-frame lighting. This file is evaluated once into a
// fresh, sandboxed context before the file's script; it returns the function that collects what
// the script changed.
(function (setup, readXML) {
    "use strict";
    var G = globalThis;
    var lines = [];
    var MAX_LINES = 100;
    var viewChosen = false;

    function finite(v, fallback) {
        v = +v;
        return isFinite(v) ? v : fallback;
    }

    // A small read-only E4X subset. Element lists offer indexed access,
    // length(), child names and @attribute values. No DTDs or host objects.
    var xmlBudget = 131072, xmlCalls = 32;
    function xmlList(items) {
        return new Proxy(Object.create(null), {
            get: function (_, key) {
                if (key === "length") return function () { return items.length; };
                if (key === "toString") return function () { return items.map(function (x) { return x.text; }).join(""); };
                if (typeof key !== "string") return undefined;
                if (key[0] === "@") {
                    var value = items.length ? items[0].attrs[key.slice(1)] : undefined;
                    return value === undefined ? "" : value;
                }
                if (key !== "" && String(+key) === key) return items[key] ? xmlList([items[key]]) : undefined;
                var children = [];
                for (var i = 0; i < items.length; i++) {
                    var list = items[i].children[key];
                    if (list) for (var j = 0; j < list.length; j++) children.push(list[j]);
                }
                return xmlList(children);
            }
        });
    }
    function XML(data) {
        var text = String(data);
        if (--xmlCalls < 0 || (xmlBudget -= text.length) < 0) throw new RangeError("3D XML limit");
        var rows = readXML(text);
        var stack = [];
        for (var i = 0; i < rows.length; i++) {
            var row = rows[i], depth = row[0], name = row[1];
            var child = { attrs: row[2], text: row[3], children: Object.create(null) };
            if (depth) {
                var parent = stack[depth - 1].children;
                if (!parent[name]) parent[name] = [];
                parent[name].push(child);
            }
            stack[depth] = child;
        }
        return xmlList([stack[0]]);
    }
    G.XML = XML;

    function Vector3(x, y, z) {
        if (!(this instanceof Vector3)) return new Vector3(x, y, z);
        this.x = finite(x, 0);
        this.y = finite(y, 0);
        this.z = finite(z, 0);
    }
    function v3(a) {
        return a && typeof a === "object" ? a : new Vector3();
    }
    Vector3.prototype.set = function (x, y, z) {
        if (x && typeof x === "object") {
            y = x.y;
            z = x.z;
            x = x.x;
        }
        this.x = +x;
        this.y = +y;
        this.z = +z;
        return this;
    };
    Vector3.prototype.add = function (v) { v = v3(v); return new Vector3(this.x + v.x, this.y + v.y, this.z + v.z); };
    Vector3.prototype.addInPlace = function (v) { return this.set(this.add(v)); };
    Vector3.prototype.addScaled = function (v, s) { v = v3(v); return new Vector3(this.x + v.x * s, this.y + v.y * s, this.z + v.z * s); };
    Vector3.prototype.addScaledInPlace = function (v, s) { return this.set(this.addScaled(v, s)); };
    Vector3.prototype.subtract = function (v) { v = v3(v); return new Vector3(this.x - v.x, this.y - v.y, this.z - v.z); };
    Vector3.prototype.subtractInPlace = function (v) { return this.set(this.subtract(v)); };
    Vector3.prototype.scale = function (s) { return new Vector3(this.x * s, this.y * s, this.z * s); };
    Vector3.prototype.scaleInPlace = function (s) { return this.set(this.scale(s)); };
    Vector3.prototype.dot = function (v) { v = v3(v); return this.x * v.x + this.y * v.y + this.z * v.z; };
    Vector3.prototype.cross = function (v) {
        v = v3(v);
        return new Vector3(this.y * v.z - this.z * v.y, this.z * v.x - this.x * v.z, this.x * v.y - this.y * v.x);
    };
    Vector3.prototype.crossInPlace = function (v) { return this.set(this.cross(v)); };
    Vector3.prototype.normalize = function () {
        var l = this.length;
        return l > 0 ? this.scaleInPlace(1 / l) : this;
    };
    Vector3.prototype.isEqual = function (v) { v = v3(v); return this.x === v.x && this.y === v.y && this.z === v.z; };
    Vector3.prototype.toString = function () { return this.x + "," + this.y + "," + this.z; };
    Object.defineProperty(Vector3.prototype, "length", {
        get: function () { return Math.sqrt(this.x * this.x + this.y * this.y + this.z * this.z); }
    });
    Object.defineProperty(Vector3.prototype, "lengthSquared", {
        get: function () { return this.x * this.x + this.y * this.y + this.z * this.z; }
    });

    function Color(r, g, b) {
        if (!(this instanceof Color)) return new Color(r, g, b);
        this.r = finite(r, 0);
        this.g = finite(g, 0);
        this.b = finite(b, 0);
    }
    Color.prototype.set = function (r, g, b) {
        if (r && typeof r === "object") {
            g = r.g;
            b = r.b;
            r = r.r;
        }
        this.r = +r;
        this.g = +g;
        this.b = +b;
        return this;
    };
    Color.prototype.set3 = Color.prototype.set;

    // Anything not modelled here: a call does nothing, so the rest of the script still runs.
    function quiet(name) {
        var target = function () {};
        return new Proxy(target, {
            get: function (t, key) {
                if (key === "toString") return function () { return "[object " + name + "]"; };
                if (key in t) return t[key];
                return quiet(name);
            },
            apply: function () { return undefined; },
            construct: function () { return quiet(name); }
        });
    }
    function lenient(object, name) {
        return new Proxy(object, {
            get: function (t, key) {
                if (key in t) return t[key];
                if (typeof key === "symbol") return undefined;
                return quiet(name + "." + key);
            }
        });
    }

    function Collection(items, byName) {
        this.items = items;
        this.byName = byName;
    }
    Object.defineProperty(Collection.prototype, "count", { get: function () { return this.items.length; } });
    Collection.prototype.getByIndex = function (i) {
        i = Math.floor(+i);
        return i >= 0 && i < this.items.length ? this.items[i] : undefined;
    };
    Collection.prototype.getByName = function (name) {
        return this.byName ? this.byName(String(name)) : undefined;
    };

    function Camera(c) {
        this.name = "DefaultView";
        this.position = new Vector3(c.position[0], c.position[1], c.position[2]);
        this.targetPosition = new Vector3(c.target[0], c.target[1], c.target[2]);
        this.up = new Vector3(c.up[0], c.up[1], c.up[2]);
        this.roll = 0;
        this.fov = c.fov === null ? 30 * Math.PI / 180 : c.fov;
        this.projectionType = c.fov === null ? "orthographic" : "perspective";
        this.viewPlaneSize = c.viewPlaneSize === null ? 1 : c.viewPlaneSize;
        this.binding = c.binding;
        this.near = -1;
        this.far = -1;
    }
    Camera.prototype.TYPE_PERSPECTIVE = "perspective";
    Camera.prototype.TYPE_ORTHOGRAPHIC = "orthographic";
    Camera.prototype.BINDING_MIN = "min";
    Camera.prototype.BINDING_MAX = "max";
    Camera.prototype.BINDING_HORIZONTAL = "horizontal";
    Camera.prototype.BINDING_VERTICAL = "vertical";
    Camera.prototype.getFullName = function () { return this.name; };
    Object.defineProperty(Camera.prototype, "targetPositionLocal", {
        get: function () { return this.targetPosition; },
        set: function (v) { this.targetPosition.set(v); }
    });
    Camera.prototype.show = function (c) {
        this.binding = c.binding;
        this.position.set(c.position[0], c.position[1], c.position[2]);
        this.targetPosition.set(c.target[0], c.target[1], c.target[2]);
        this.up.set(c.up[0], c.up[1], c.up[2]);
        this.roll = 0;
        if (c.fov === null) {
            this.projectionType = "orthographic";
            if (c.viewPlaneSize !== null) this.viewPlaneSize = c.viewPlaneSize;
        } else {
            this.projectionType = "perspective";
            this.fov = c.fov;
        }
    };
    function snapshot(c) {
        return [c.position.x, c.position.y, c.position.z, c.targetPosition.x, c.targetPosition.y, c.targetPosition.z,
            c.up.x, c.up.y, c.up.z, c.roll, c.fov, c.projectionType, c.viewPlaneSize, c.binding].join("|");
    }

    var camera = new Camera(setup.camera);
    var cameraStart = snapshot(camera);

    function Node(name) {
        this.name = name;
        this.visible = true;
        this.opacity = 1;
        this.renderMode = "default";
        this.hitEnabled = true;
        this.parent = null;
        this.firstChild = null;
        this.nextSibling = null;
        this.transform = quiet("Matrix4x4");
    }
    Node.prototype.getFullName = function () { return this.name; };
    Node.prototype.detachFromCurrentAnimation = function () {};
    Node.prototype.computeBoundingBox = function () { return box(); };
    Node.prototype.setColor = function () {};

    var nodes = [];
    var nodeByName = {};
    function node(name) {
        if (Object.prototype.hasOwnProperty.call(nodeByName, name)) return nodeByName[name];
        // A file whose names this reader does not list answers any name; one that lists them,
        // only those.
        if (setup.nodes.length > 0) return undefined;
        if (nodes.length >= 10000) return undefined;
        var n = new Node(name);
        nodeByName[name] = n;
        nodes.push(n);
        return n;
    }
    for (var i = 0; i < setup.nodes.length; i++) {
        var n = new Node(setup.nodes[i]);
        if (!Object.prototype.hasOwnProperty.call(nodeByName, n.name)) nodeByName[n.name] = n;
        nodes.push(n);
    }

    function box() {
        var b = setup.bounds;
        var min = new Vector3(b[0], b[1], b[2]);
        var max = new Vector3(b[3], b[4], b[5]);
        return { min: min, max: max, center: min.add(max).scale(0.5) };
    }

    var background = null;
    var backgroundObject = {
        setColor: function (top) {
            if (top && typeof top === "object") background = [top.r, top.g, top.b];
        },
        getColor: function () {
            var c = background || setup.background || [1, 1, 1];
            return new Color(c[0], c[1], c[2]);
        }
    };
    var lightStart = "file";
    var renderStart = "default";
    var lights = [];
    function createLight() {
        if (lights.length >= 8) throw new RangeError("3D light limit");
        var light = { type: "infinite", brightness: 1, color: new Color(1, 1, 1), direction: new Vector3(0, 0, -1) };
        lights.push(light);
        return light;
    }
    var scene = {
        cameras: new Collection([camera], function (name) { return name === camera.name ? camera : undefined; }),
        nodes: new Collection(nodes, node),
        meshes: new Collection(nodes, node),
        lights: new Collection(lights, null),
        createLight: createLight,
        materials: new Collection([], null),
        animations: new Collection([], null),
        background: backgroundObject,
        lightScheme: lightStart,
        renderMode: renderStart,
        selectedNode: null,
        showGrid: false,
        showAxes: false,
        smoothing: true,
        computeBoundingBox: box,
        update: function () {}
    };
    scene.lights.removeByIndex = function (index) {
        if (Number.isInteger(index) && index >= 0 && index < lights.length) lights.splice(index, 1);
    };
    var lightModes = { FILE: "file", NONE: "none", WHITE: "white", DAY: "day", BRIGHT: "bright", PRIMARY: "rgb", NIGHT: "night",
        BLUE: "blue", RED: "red", CUBE: "cube", CAD: "cad", HEADLAMP: "headlamp" };
    for (var k in lightModes) scene["LIGHT_MODE_" + k] = lightModes[k];
    var renderModes = ["solid", "solid wireframe", "transparent", "transparent wireframe", "bounding box", "transparent bounding box",
        "transparent bounding box outline", "wireframe", "shaded wireframe", "hidden wireframe", "vertices", "shaded vertices",
        "illustration", "solid outline", "shaded illustration", "default"];
    for (var r = 0; r < renderModes.length; r++) scene["RENDER_MODE_" + renderModes[r].toUpperCase().replace(/ /g, "_")] = renderModes[r];
    scene = lenient(scene, "scene");

    var views = setup.views;
    function viewIndex(which) {
        if (typeof which === "number") return Math.floor(which);
        var name = String(which);
        for (var i = 0; i < views.length; i++) if (views[i].name === name) return i;
        return -1;
    }
    var current = -1;
    var renderHandlers = [];
    function RenderEventHandler() {}
    var runtime = lenient({
        get viewCount() { return views.length; },
        setView: function (which) {
            var i = viewIndex(which);
            if (i < 0 || i >= views.length || !views[i].camera) return false;
            camera.show(views[i].camera);
            if (views[i].background) background = views[i].background.slice(0, 3);
            current = i;
            viewChosen = true;
            return true;
        },
        getView: function () { return current >= 0 ? (views[current].name || current) : undefined; },
        addEventHandler: function (handler) {
            if (handler instanceof RenderEventHandler && renderHandlers.indexOf(handler) < 0) {
                if (renderHandlers.length >= 16) throw new RangeError("3D render handler limit");
                renderHandlers.push(handler);
            }
        },
        removeEventHandler: function (handler) {
            var i = renderHandlers.indexOf(handler);
            if (i >= 0) renderHandlers.splice(i, 1);
        },
        refresh: function () {}
    }, "runtime");

    var canvas = lenient({
        background: backgroundObject,
        getCamera: function () { return camera; },
        setCamera: function () {}
    }, "canvas");

    var console = {
        println: function (s) { if (lines.length < MAX_LINES) lines.push(String(s)); },
        show: function () {},
        hide: function () {},
        clear: function () {}
    };

    var handlers = ["MouseEventHandler", "KeyEventHandler", "TimeEventHandler", "CameraEventHandler", "MenuEventHandler",
        "SelectionEventHandler", "ToolEventHandler", "ActivationEventHandler", "Matrix4x4", "Ray", "Plane3",
        "Matrix3x3", "TextureMapper"];
    for (var h = 0; h < handlers.length; h++) G[handlers[h]] = quiet(handlers[h]);
    G.RenderEventHandler = RenderEventHandler;
    G.Vector3 = Vector3;
    G.Color = Color;
    G.scene = scene;
    G.runtime = runtime;
    G.canvas = canvas;
    // A private single-annotation view of the scene. No document access.
    G.host = quiet("host");
    // Optional-content groups belong to the page. The isolated scene has none.
    G.host.pageNum = 0;
    G.host.getOCGs = function () { return []; };
    G.host.getAnnots3D = function (page) {
        if (page !== undefined && +page !== 0) return [];
        return [{ activated: true, context3D: G }];
    };
    G.console = console;

    // What the script changed, as plain data the host reads and checks.
    return function (render) {
        // The context only lives for the first frame. A camera-aligned
        // infinite light can be retained by the native moving headlamp.
        var out = { nodes: [] };
        if (render) {
            try {
                var handlers = renderHandlers.slice();
                for (var h = 0; h < handlers.length; h++) {
                    if (typeof handlers[h].onEvent === "function") handlers[h].onEvent({});
                }
            } catch (_) {
                out.renderError = "A 3D first-frame handler failed";
            }
        }
        out.console = lines.slice(0, MAX_LINES);
        if (viewChosen || snapshot(camera) !== cameraStart) {
            out.camera = {
                position: [camera.position.x, camera.position.y, camera.position.z],
                target: [camera.targetPosition.x, camera.targetPosition.y, camera.targetPosition.z],
                up: [camera.up.x, camera.up.y, camera.up.z],
                binding: camera.binding,
                roll: camera.roll,
                fov: camera.fov,
                orthographic: camera.projectionType === "orthographic",
                viewPlaneSize: camera.viewPlaneSize
            };
        }
        if (current >= 0) out.view = current;
        if (background) out.background = [background[0], background[1], background[2]];
        if (scene.lightScheme !== lightStart) out.lightScheme = String(scene.lightScheme);
        else if (lights.length === 1 && lights[0].type === "infinite" && lights[0].brightness > 0) {
            var forward = new Vector3().set(camera.targetPosition).subtract(camera.position).normalize();
            var d = new Vector3().set(lights[0].direction);
            if (isFinite(d.length) && forward.dot(d) > 0.999 * d.length) out.lightScheme = "headlamp";
        }
        out.lights = [];
        for (var k = 0; k < lights.length && k < 8; k++) {
            var lamp = lights[k];
            if (!lamp || lamp.type !== "infinite" || !lamp.color || !lamp.direction || !(lamp.brightness > 0)) continue;
            var c = lamp.color, dir = lamp.direction;
            out.lights.push({ rgb: [c.r * lamp.brightness, c.g * lamp.brightness, c.b * lamp.brightness],
                direction: [dir.x, dir.y, dir.z] });
        }
        if (scene.renderMode !== renderStart) out.renderMode = String(scene.renderMode);
        for (var i = 0; i < nodes.length && out.nodes.length < 10000; i++) {
            var n = nodes[i];
            if (n.visible !== true || n.opacity !== 1 || n.renderMode !== "default") {
                out.nodes.push({ name: n.name, visible: !!n.visible, opacity: +n.opacity, renderMode: String(n.renderMode) });
            }
        }
        return out;
    };
})
