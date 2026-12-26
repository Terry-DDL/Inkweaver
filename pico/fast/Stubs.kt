// The few names of the PICO SDK that otherwise pure files use, only for tools/fast.sh. Gradle never sees this file.
package com.pico.spatial.core.math

class Vector3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)
class EulerAngles(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)
class Transform(val position: Vector3, val rotation: EulerAngles, val scale: Vector3)
