#
# Copyright 2024-2026 the original author or authors.
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
#     https://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.
#
"""Recompute the similarity column of a semantic-cache pair file with a local model.

Usage: python embed_pairs.py <pairs.tsv> [model]   (requires: pip install fastembed)
Rewrites the file in place; the first three columns are kept, the fourth is replaced.
"""
import sys

import numpy as np
from fastembed import TextEmbedding


def main() -> None:
    path = sys.argv[1]
    model_name = sys.argv[2] if len(sys.argv) > 2 else "BAAI/bge-small-zh-v1.5"
    with open(path, encoding="utf-8") as f:
        header, *rows = [line.rstrip("\n").split("\t") for line in f if line.strip()]
    model = TextEmbedding(model_name)

    def embed(texts):
        vectors = np.array(list(model.embed(texts)))
        return vectors / np.linalg.norm(vectors, axis=1, keepdims=True)

    sims = (embed([r[1] for r in rows]) * embed([r[2] for r in rows])).sum(axis=1)
    with open(path, "w", encoding="utf-8") as f:
        f.write("\t".join(header[:3] + ["similarity"]) + "\n")
        for row, sim in zip(rows, sims):
            f.write("\t".join(row[:3] + [f"{sim:.4f}"]) + "\n")
    for kind in ("neg", "pos"):
        values = np.array([s for r, s in zip(rows, sims) if r[0] == kind])
        print(f"{kind}: n={len(values)} median={np.median(values):.3f} >=0.95: {(values >= 0.95).sum()}")


if __name__ == "__main__":
    main()
