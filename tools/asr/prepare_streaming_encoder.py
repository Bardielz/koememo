"""Prepare the optional single-stream X-ASR encoder from the published INT8 model."""

import argparse
import hashlib
import os
from pathlib import Path
import tempfile


INPUT_SHA = "68633dced8b8891be5b9309496cd939bbeba9188f1c1774957196f11a491aa25"
OUTPUT_SHA = "0bb7949fa9991b39ea79824c394ee7a3e44d1a3fe152e26f5b824017abd821b8"


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("model_folder", type=Path)
    directory = parser.parse_args().model_folder
    source = directory / "encoder.int8.onnx"
    target = directory / "encoder.single.int8.onnx"
    if digest(source) != INPUT_SHA:
        parser.error("unexpected encoder.int8.onnx SHA-256")
    if target.exists():
        if digest(target) == OUTPUT_SHA:
            print(target)
            return
        parser.error("a different encoder.single.int8.onnx already exists")
    os.environ["ONNXSIM_FIXED_POINT_ITERS"] = "3"
    import onnx
    from onnxsim import simplify

    graph = onnx.load(source)
    shapes = {value.name: [dim.dim_value or 1 for dim in value.type.tensor_type.shape.dim]
              for value in graph.graph.input}
    fixed, valid = simplify(graph, overwrite_input_shapes=shapes)
    if not valid:
        raise ValueError("ONNX simplification failed")
    with tempfile.TemporaryDirectory(dir=directory) as stage:
        output = Path(stage) / target.name
        onnx.save(fixed, output)
        if digest(output) != OUTPUT_SHA:
            raise ValueError("unexpected output SHA-256; check onnx and onnxsim versions")
        os.link(output, target)
    print(target)


if __name__ == "__main__":
    main()
