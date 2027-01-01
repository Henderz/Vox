C API headers of ONNX Runtime 1.28.2, unchanged, from
https://github.com/microsoft/onnxruntime/tree/v1.28.2/include/onnxruntime/core/session (MIT, see LICENSE).

The library itself comes with sherpa-onnx. When updating sherpa-onnx, check its ONNX Runtime version: a newer one still
supports these headers, an older one does not, and then the cleanup model can't be loaded.
