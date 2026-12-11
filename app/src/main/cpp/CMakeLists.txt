cmake_minimum_required(VERSION 3.22)
project(cellhost CXX)
# Biblioteca mínima: faz o Gradle empacotar a libc++_shared.so no APK.
add_library(cellhost_stl SHARED stl.cpp)
