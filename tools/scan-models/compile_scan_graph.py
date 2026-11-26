"""Compile pinned local scanner networks into fixed-shape ONNX for the Rust RTen runtime.
The source graph, compiled weights and individual tensors remain local comparison inputs.
"""
import argparse
import hashlib
import struct
from pathlib import Path
import numpy as np

GRAPHS = {
    'background': '510129b077aa56dc249450745538c84b1e643ade1469c46795e2139276018db5',
    'book-curve-outline': 'b2046d3a8d3004822c5d22d0c37b4232b903081516d868e4d32f81c51f9f9dbe',
    'book-turn': '3a0f3a3994f817e412a6221ec80b1d8521337ac07ec6df189aa0c84abdb88f2b',
    'coarse': '3df415c62595af08aedd2f097ecdd0ea2a580bc2b8f5e4afa5d48f81c423a8ff',
    'dewarp': '6d521b36bda97fb9c51f9ca3c6fd4accf75093012c774e099c870c04e3d6f9c6',
    'fine': '74403d63cfffeb90b0787b860eba4a47f193a94c20383574282f3c1d3b53a4cb',
    'legacy': '3915980ba0c001efdd0e11027aacdbf3adad61fe960666113cc6bb7391ee4444',
    'page-border': '245172dd18d995c6e65f0dec8359e129036808cfaf654fbcdca5f6eeaa1f2807',
    'page-dewarp-false': 'c6a53ea51aa0e9f17279715667121bbc9619bc0ef63d1ca14ad311c4006f86db',
    'page-dewarp-true': '09fc77bee2831c6c8d451ab21d0d403ae6462000127e872e6441edb49e248776',
    'radar': '4bc39e3f8f857eb876f37a01aaae14a7a66ce6fda491d311100bfaceda43eefe',
}


class Tables:
    def __init__(self, data, digest):
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError('unrecognized source graph')
        self.data = data

    def number(self, pos, fmt='i'):
        return struct.unpack_from('<' + fmt, self.data, pos)[0]

    def indirect(self, pos):
        return pos + self.number(pos, 'I')

    def field(self, table, index):
        vt = table - self.number(table)
        slot = 4 + index * 2
        off = self.number(vt + slot, 'H') if slot < self.number(vt, 'H') else 0
        return table + off if off else None

    def scalar(self, table, index, fmt='i', default=0):
        pos = self.field(table, index)
        return self.number(pos, fmt) if pos else default

    def child(self, table, index):
        pos = self.field(table, index)
        return self.indirect(pos) if pos else None

    def vector(self, table, index, dtype='<i4'):
        vec = self.child(table, index)
        return np.frombuffer(self.data, dtype, self.number(vec, 'I'), vec + 4) if vec else np.empty(0, dtype)


def palette_weights(raw, shape):
    """MNN dense IDST weights use a signed palette and MSB-first packed indices."""
    dimensions = int(raw[0])
    if not 1 <= dimensions <= 4:
        raise ValueError('invalid weight palette rank')
    dims = np.frombuffer(raw, '<u2', dimensions, 1)
    count = int(np.prod(dims))
    if count != int(np.prod(shape)) or dims[0] != shape[0]:
        raise ValueError('weight palette shape differs from convolution')
    offset = 1 + 2 * dimensions
    colors = int(raw[offset]) or 256
    palette = np.sort(raw[offset + 1:offset + 1 + colors].view('i1'))
    bits = max(1, (colors - 1).bit_length())
    packed = raw[offset + 1 + colors:]
    if len(packed) != (count * bits + 7) // 8:
        raise ValueError('invalid packed weight length')
    groups = np.unpackbits(packed, count=count * bits).reshape(count, bits)
    indices = groups @ (1 << np.arange(bits - 1, -1, -1, dtype=np.int32))
    if np.any(indices >= colors):
        raise ValueError('invalid palette index')
    return palette[indices].reshape(shape).astype('<f4')


# ONNX field numbers. Only the fixed numeric, string and repeated fields used here are written.
def varint(u):
    out = bytearray()
    u = int(u) & ((1 << 64) - 1)
    while u >= 128:
        out.append(128 | (u & 127))
        u >>= 7
    out.append(u)
    return bytes(out)


def integer(k, n):
    return varint(k * 8) + varint(n)


def data(k, b):
    if isinstance(b, str):
        b = b.encode()
    return varint(k * 8 + 2) + varint(len(b)) + b


def tensor(name, a):
    dtype = 1 if a.dtype.kind == 'f' else 7
    a = a.astype('<f4' if dtype == 1 else '<i8')
    return b''.join(integer(1, d) for d in a.shape) + integer(2, dtype) + data(8, name) + data(9, a.tobytes())


def value(name, shape):
    dims = b''.join(data(1, integer(1, d)) for d in shape)
    return data(1, name) + data(2, data(1, integer(1, 1) + data(2, dims)))


def attribute(name, item):
    if isinstance(item, float):
        return data(1, name) + integer(20, 1) + varint(2 * 8 + 5) + struct.pack('<f', item)
    if isinstance(item, str):
        return data(1, name) + integer(20, 3) + data(4, item)
    if isinstance(item, (int, np.integer)):
        return data(1, name) + integer(20, 2) + integer(3, item)
    return data(1, name) + integer(20, 7) + b''.join(integer(8, i) for i in item)


class Compiler:

    def __init__(self, buf, graph='page-border'):
        self.graph = graph
        self.t = Tables(buf, GRAPHS[graph])
        self.nodes = []
        self.weights = []
        self.shapes = {}
        self.constants = {}
        self.aliases = {}
        self.output = None

    def const(self, name, values):
        a = np.asarray(values)
        self.constants[name] = a
        self.shapes[name] = a.shape
        self.weights.append(data(5, tensor(name, a)))
        return name

    def op(self, kind, inputs, output, shape, **attrs):
        msg = b''.join((data(1, name) for name in inputs)) + data(2, output) + data(3, output) + data(4, kind)
        self.nodes.append(data(1, msg + b''.join((data(5, attribute(k, v)) for k, v in attrs.items()))))
        self.shapes[output] = tuple((int(x) for x in shape))

    def conv(self, p, inputs, y):
        """Decode embedded kernels, or attach the shared kernel supplied as a tensor input."""
        x = inputs[0]
        t = self.t
        c = t.child(p, 0)
        pad_x, pad_y, kx, ky, sx, sy, dx, dy = [t.scalar(c, k, default=0 if k < 2 else 1) for k in range(8)]
        group, oc, ic = [t.scalar(c, k, default=1) for k in (9, 10, 11)]
        q = t.child(p, 3)
        if len(inputs) == 2:
            parameters = inputs.copy()
        else:
            encoding = t.scalar(q, 2) if q is not None else None
            if encoding is None:
                weights = t.vector(p, 1, '<f4').reshape(oc, ic // group, ky, kx)
            elif encoding in (1, 4):
                # Every pinned int8 graph uses the symmetric float weight path.
                if t.scalar(q, 9) != 0 or t.scalar(q, 4, 'f') != 1 or t.scalar(q, 8) != 0:
                    raise ValueError('unsupported quantization parameters')
                shape = (oc, ic // group, ky, kx)
                if encoding == 1:
                    weights = palette_weights(t.vector(q, 0, 'u1'), shape)
                else:
                    weights = t.vector(q, 0, 'i1').reshape(shape).astype('<f4')
                weights *= t.vector(q, 1, '<f4').reshape(oc, 1, 1, 1)
            elif encoding == 3:
                raw = t.vector(q, 0, 'u1')
                weights = raw.view('<f2').reshape(oc, ic // group, ky, kx).astype('<f4')
            else:
                raise ValueError(f'unsupported convolution encoding {encoding}')
            parameters = [x, self.const(y + 'w', weights)]
            bias = t.vector(p, 2, '<f4')
            if bias.size:
                parameters.append(self.const(y + 'b', bias))
        _, channels, h, width = self.shapes[x]
        assert channels == ic
        shape = (1, oc, (h + 2 * pad_y - dy * (ky - 1) - 1) // sy + 1, (width + 2 * pad_x - dx * (kx - 1) - 1) // sx + 1)
        relu, relu6 = (t.scalar(c, 12, 'B'), t.scalar(c, 13, 'B'))
        out = y + 'conv' if relu or relu6 else y
        self.op('Conv', parameters, out, shape, group=group, pads=[pad_y, pad_x, pad_y, pad_x], strides=[sy, sx], dilations=[dy, dx])
        if relu6:
            self.op('Clip', [out, 'z', 'six'], y, shape)
        elif relu:
            self.op('Relu', [out], y, shape)

    def translate(self, kind, p, ins, y):
        """Preserve NCHW values and evaluate shape-only operators at conversion time."""
        t = self.t
        x = ins[0] if ins else None
        shape = self.shapes.get(x, ())
        if kind == 34:
            self.shapes[y] = tuple(t.vector(p, 0))
        elif kind == 11:
            typ = t.scalar(p, 2, 'B')
            dim = tuple(t.vector(p, 0))
            if typ == 19:
                a = t.vector(p, 3, 'u1').view('<f2').astype('<f4')
            elif typ in (1, 3):
                a = t.vector(p, 7 if typ == 1 else 5, '<f4' if typ == 1 else '<i4')
            else:
                raise ValueError(f'unsupported constant data type {typ}')
            self.const(y, a.reshape(dim))
        elif kind in (12, 13):
            self.conv(p, ins, y)
        elif kind == 129:
            assert {t.scalar(p, 0, 'B'), t.scalar(p, 1, 'B')} <= {0, 2}
            self.aliases[y] = x
            self.shapes[y] = shape
        elif kind == 7:
            k = t.scalar(p, 0)
            a, b = ins
            if a in self.constants and b in self.constants:
                fn = {0: np.add, 1: np.subtract, 2: np.multiply, 7: np.divide, 12: np.less, 19: np.mod}[k]
                self.const(y, fn(self.constants[a], self.constants[b]))
            else:
                self.op({0: 'Add', 1: 'Sub', 2: 'Mul', 3: 'Div', 7: 'Div'}[k], ins, y, np.broadcast_shapes(shape, self.shapes[b]))
        elif kind == 9:
            dtype = {1: np.float32, 3: np.int32}[t.scalar(p, 1)]
            self.const(y, self.constants[x].astype(dtype))
        elif kind == 101:
            operation = t.scalar(p, 0)
            if operation == 2 and x in self.constants:
                self.const(y, np.floor(self.constants[x]))
            elif operation == 4:
                self.op('Mul', [x, x], y, shape)
            else:
                raise ValueError(f'unsupported unary operation {operation}')
        elif kind == 69:
            slope = t.scalar(p, 0, 'f')
            self.op('LeakyRelu', ins, y, shape, alpha=slope)
        elif kind == 22:
            assert t.scalar(p, 0, 'B') == 1 and len(ins) == 2
            self.op('Add', ins, y, np.broadcast_shapes(*(self.shapes[n] for n in ins)))
        elif kind == 47:
            pool = t.scalar(p, 7, 'B')
            assert pool in (0, 1)
            name = 'AveragePool' if pool == 1 else 'MaxPool'
            if t.scalar(p, 2, 'B'):
                self.op('Global' + name, ins, y, [*shape[:2], 1, 1])
            else:
                kx, ky, sx, sy = (t.scalar(p, j) for j in (3, 4, 5, 6))
                px, py = t.scalar(p, 0), t.scalar(p, 1)
                pads = list(t.vector(p, 11))
                if pads and pads != [py, px, py, px]:
                    raise ValueError('unexpected asymmetric pooling padding')
                if t.scalar(p, 8, 'B') != 0:
                    raise ValueError('unsupported non-CAFFE pooling padding mode')
                ceil = t.scalar(p, 10, 'B', default=1)
                extra_y, extra_x = (sy - 1, sx - 1) if ceil else (0, 0)
                dims = [*shape[:2], (shape[2] + 2*py - ky + extra_y) // sy + 1,
                        (shape[3] + 2*px - kx + extra_x) // sx + 1]
                attrs = {'pads': [py, px, py, px]} if px or py else {}
                if ceil:
                    attrs['ceil_mode'] = 1
                self.op(name, ins, y, dims, kernel_shape=[ky, kx], strides=[sy, sx], **attrs)
        elif kind == 68:
            axes = list(t.vector(p, 1))
            keep = t.scalar(p, 3, 'B')
            reduced = {j % len(shape) for j in axes}
            dims = [1 if i in reduced else d for i,d in enumerate(shape) if keep or i not in reduced]
            name = {3: 'ReduceMean', 4: 'ReduceMax'}[t.scalar(p, 0, 'B')]
            self.op(name, ins, y, dims, axes=axes, keepdims=keep)
        elif kind == 73:
            if len(ins) == 1:
                ins = [x, self.const(y + 'dims', t.vector(p, 0))]
            sizes = self.constants[ins[1]].flatten().tolist()
            sizes = [shape[i] if dim == 0 else dim for i, dim in enumerate(sizes)]
            if -1 in sizes:
                sizes[sizes.index(-1)] = -int(np.prod(shape)) // int(np.prod(sizes))
            self.op('Reshape', ins, y, sizes)
        elif kind == 46:
            perm = list(t.vector(p, 0))
            self.op('Transpose', ins, y, [shape[i] for i in perm], perm=perm)
        elif kind == 39:
            assert not (t.scalar(p, 1, 'B') or t.scalar(p, 2, 'B'))
            other = self.shapes[ins[1]]
            assert shape[-1] == other[-2]
            self.op('MatMul', ins, y, (*np.broadcast_shapes(shape[:-2], other[:-2]), shape[-2], other[-1]))
        elif kind == 85:
            self.op('Softmax', ins, y, shape, axis=t.scalar(p, 0))
        elif kind == 70:
            self.op('Clip', [x, 'z', 'six'], y, shape)
        elif kind == 81:
            self.op('Sigmoid', ins, y, shape)
        elif kind == 80:
            self.const(y, np.array(shape, dtype='i8'))
        elif kind == 66:
            self.const(y, np.array(len(shape), dtype='i8'))
        elif kind == 107:
            self.const(y, np.expand_dims(self.constants[x], tuple(t.vector(p, 0))))
        elif kind == 118:
            idx, updates, sh = (self.constants[n] for n in ins)
            a = np.zeros(tuple(sh), dtype=updates.dtype)
            for key, v in zip(idx, updates):
                a[tuple(np.atleast_1d(key))] += v
            self.const(y, a)
        elif kind == 257:
            self.const(y, np.where(*(self.constants[n] for n in ins)))
        elif kind == 27:
            self.const(y, np.full(tuple(self.constants[x]), self.constants[ins[1]]))
        elif kind == 91:
            a, start, end, step = (self.constants[n] for n in ins)
            self.const(y, a[tuple((slice(i, j, k) for i, j, k in zip(start, end, step)))])
        elif kind == 90:
            self.const(y, self.constants[x].squeeze())
        elif kind == 31:
            a, inds, axis = (self.constants[n] for n in ins)
            self.const(y, np.take(a, inds, axis=int(axis)))
        elif kind == 10:
            axis = t.scalar(p, 0)
            if all((n in self.constants for n in ins)):
                self.const(y, np.concatenate([self.constants[n] for n in ins], axis=axis))
            else:
                dims = list(shape)
                dims[axis] = sum((self.shapes[n][axis] for n in ins))
                self.op('Concat', ins, y, dims, axis=axis)
        elif kind == 95:
            self.op('Tanh', ins, y, shape)
        elif kind == 45:
            pad_mode = t.scalar(p, 0, 'B')
            if len(ins) != 2 or pad_mode not in (0, 1):
                raise ValueError('expected constant or reflection padding')
            widths = self.constants[ins[1]].reshape(len(shape), 2)
            begins, ends = widths.T
            sizes = tuple(np.array(shape) + begins + ends)
            pads = self.const(y + 'pads', np.concatenate((begins, ends)).astype('i8'))
            self.op('Pad', [x, pads], y, sizes, mode='reflect' if pad_mode == 1 else 'constant')
        elif kind == 35:
            if len(ins) == 1:
                width, height = t.scalar(p, 2), t.scalar(p, 3)
                if not width or not height:
                    width = int(shape[3] * t.scalar(p, 0, 'f'))
                    height = int(shape[2] * t.scalar(p, 1, 'f'))
                if min(width, height) <= 0:
                    raise ValueError('expected positive resize dimensions')
                ins = [x, self.const(y + 'sizes', np.array([*shape[:2], height, width], dtype='i8'))]
            size = self.constants[ins[1]].tolist()
            mode = t.scalar(p, 4)
            explicit = t.scalar(p, 10, 'B')
            if explicit:
                coordinates = {
                    1: 'align_corners', 2: 'half_pixel',
                    3: 'pytorch_half_pixel', 4: 'asymmetric',
                }.get(explicit)
            else:
                # Older FlatBuffers can specify alignment through the flag fields.
                coordinates = ('half_pixel' if t.scalar(p, 6, 'B') and mode == 2 else
                               'align_corners' if t.scalar(p, 5, 'B') else 'asymmetric')
            if mode == 2 and coordinates is not None:
                attrs = {'mode': 'linear', 'coordinate_transformation_mode': coordinates}
            elif mode == 1 and coordinates == 'asymmetric':
                attrs = {'mode': 'nearest', 'coordinate_transformation_mode': coordinates,
                         'nearest_mode': 'floor'}
            else:
                raise ValueError(f'unsupported MNN interpolation mode {mode} / coordinates {explicit}')
            self.op('Resize', [x, '', '', ins[1]], y, size, **attrs)
        else:
            raise ValueError(f'unimplemented MNN op {kind}')

    def compile(self, stop):
        self.const('z', np.array(0, dtype='f'))
        self.const('six', np.array(6, dtype='f'))
        t = self.t
        ops = t.child(t.indirect(0), 3)
        count = t.number(ops, 'I')
        for i in range(count):
            p = t.indirect(ops + 4 + 4 * i)
            ins = ['v' + str(k) for k in t.vector(p, 0)]
            ins = [self.aliases.get(n, n) for n in ins]
            outputs = ['v' + str(n) for n in t.vector(p, 4)]
            y = outputs[-1]
            kind, params = t.scalar(p, 5), t.child(p, 2)
            if kind == 83:
                axis = t.scalar(params, 0)
                shape = self.shapes[ins[0]]
                points = t.vector(params, 1)
                if t.scalar(params, 2, 'B') == 0:
                    # MNN CAFFE Slice points are cumulative channel boundaries.
                    sizes = np.diff([0, *points, shape[axis]])
                else:
                    # Non-CAFFE Slice points describe the individual output sizes.
                    sizes = points
                if len(outputs) != len(sizes) or sum(sizes) != shape[axis] or any(n <= 0 for n in sizes):
                    raise ValueError('invalid channel split')
                msg = data(1, ins[0]) + data(1, self.const(y + 'sizes', sizes))
                msg += b''.join(data(2, out) for out in outputs)
                self.nodes.append(data(1, msg + data(3, y + 'split') + data(4, 'Split') + data(5, attribute('axis', axis))))
                for out, size in zip(outputs, sizes):
                    dims = list(shape)
                    dims[axis] = int(size)
                    self.shapes[out] = tuple(dims)
            else:
                if len(outputs) != 1:
                    raise ValueError('expected a single output')
                self.translate(kind, params, ins, y)
            if i == stop:
                break
        self.output = self.aliases.get(y, y)
        g = b''.join(self.nodes) + data(2, self.graph) + b''.join(self.weights)
        g += data(11, value('v0', self.shapes['v0'])) + data(12, value(self.output, self.shapes[self.output]))
        return integer(1, 8) + data(2, 'pdfcraft') + data(7, g) + data(8, integer(2, 13))
if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('source', type=Path)
    parser.add_argument('out', type=Path)
    parser.add_argument('--graph', choices=GRAPHS, default='page-border')
    parser.add_argument('--stop', type=int, default=None)
    args = parser.parse_args()
    compiler = Compiler(args.source.read_bytes(), args.graph)
    args.out.write_bytes(compiler.compile(args.stop))
    print(compiler.output, compiler.shapes[compiler.output], len(compiler.nodes), 'ONNX computation nodes')
