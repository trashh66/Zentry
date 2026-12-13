"""Halves the size of a Piper/VITS voice model by storing its big weights as 16-bit numbers"""
import sys, onnx, numpy as np
from onnx import numpy_helper, TensorProto, helper
src, dst = sys.argv[1], sys.argv[2]
m = onnx.load(src)
g = m.graph
new_inits = []; casts = []
saved = 0
for t in g.initializer:
    if t.data_type == TensorProto.FLOAT and t.raw_data and len(t.raw_data) >= 4096:
        a = numpy_helper.to_array(t)
        h = a.astype(np.float16)
        if np.all(np.isfinite(h)):
            tmp = t.name + "__fp16"
            nt = numpy_helper.from_array(h, tmp)
            new_inits.append(nt)
            casts.append(helper.make_node("Cast", [tmp], [t.name], to=TensorProto.FLOAT, name="cast_" + t.name))
            saved += len(t.raw_data) - h.nbytes
            continue
    new_inits.append(t)
del g.initializer[:]
g.initializer.extend(new_inits)
nodes = list(g.node)
del g.node[:]
g.node.extend(casts + nodes)
onnx.save(m, dst)
print("saved MB", saved/1e6)
