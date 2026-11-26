"""Compile pinned local scanner networks into fixed-shape ONNX for the Rust RTen runtime.
The source graph, compiled weights and individual tensors remain local comparison inputs.
"""
import argparse
import hashlib
import struct
from pathlib import Path
import numpy as np

GRAPHS = {
    'page-border': '245172dd18d995c6e65f0dec8359e129036808cfaf654fbcdca5f6eeaa1f2807',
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
            encoding = t.scalar(q, 2)
            if encoding == 4 and len(t.vector(q, 1)) == oc:
                weights = t.vector(q, 0, 'i1').reshape(oc, ic // group, ky, kx).astype('<f4')
                weights *= t.vector(q, 1, '<f4').reshape(-1, 1, 1, 1)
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
                fn = {0: np.add, 1: np.subtract, 2: np.multiply, 12: np.less, 19: np.mod}[k]
                self.const(y, fn(self.constants[a], self.constants[b]))
            else:
                self.op({0: 'Add', 1: 'Sub', 2: 'Mul'}[k], ins, y, np.broadcast_shapes(shape, self.shapes[b]))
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
                assert t.scalar(p, 0) == t.scalar(p, 1) == 0
                dims = [*shape[:2], (shape[2] - ky) // sy + 1, (shape[3] - kx) // sx + 1]
                self.op(name, ins, y, dims, kernel_shape=[ky, kx], strides=[sy, sx])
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
                a[tuple(key)] += v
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
        elif kind == 35:
            size = self.constants[ins[1]].tolist()
            assert t.scalar(p, 4) == 2 and t.scalar(p, 6, 'B') == 1 and (t.scalar(p, 5, 'B') == 0)
            self.op('Resize', [x, '', '', ins[1]], y, size, mode='linear', coordinate_transformation_mode='half_pixel')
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
            y = 'v' + str(t.vector(p, 4).item())
            self.translate(t.scalar(p, 5), t.child(p, 2), ins, y)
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
