#include <string>

extern "C" int cellhost_stl_size() {
    return static_cast<int>(std::string("cellhost").size());
}
