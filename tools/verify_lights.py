"""Offline reference for the two point lights. No PICO runtime required."""
import json
import math
from pathlib import Path

data = json.loads((Path(__file__).resolve().parents[1] / 'fixtures/ridges.json').read_text())
upper, lower = data['upper_light'], data['lower_light']
D, width, water = data['paper_z'], data['paper_width'], data['water_y']


def thread(x, h):
    if not math.isfinite(h) or h < 0:
        raise ValueError("Expected a finite nonnegative height")
    gap = upper[1] - lower[1]
    scale = gap / (gap + h)
    return (x * scale, upper[1] + (water - upper[1]) * scale, D * scale)


def project(light, point):
    # Independent forward check: intersect a ray from the lamp with the paper.
    t = (D - light[2]) / (point[2] - light[2])
    return tuple(a + (b-a)*t for a,b in zip(light, point))


def check(actual, expected):
    if len(actual) != len(expected) or any(
        not math.isclose(a,b,abs_tol=1e-9,rel_tol=0) for a,b in zip(actual,expected)
    ):
        raise AssertionError((actual,expected))


def sample(profile, u):
    values = profile['heights']
    k = u * (len(values)-1)
    i = min(int(k), len(values)-2)
    return values[i] + (values[i+1]-values[i])*(k-i)


def run():
    for row in data['reference_points']:
        check(thread(row['paper_x'],row['height']), row['thread_xyz'])
    for bad in (-0.1, float('nan'), float('inf')):
        try:
            thread(0,bad)
        except ValueError:
            continue
        raise AssertionError("Invalid height accepted")
    depth = [thread(0,i/100)[2] for i in range(61)]
    if not all(0 < b < a <= D for a,b in zip(depth,depth[1:])):
        raise AssertionError('Depth must decrease as the ridge rises')
    total = 0
    for profile in data['profiles']:
        for i in range(128):
            u = i/127
            x = width*(u-0.5)
            h = sample(profile,u)
            p = thread(x,h)
            check(project(upper,p),(x,water,D))
            check(project(lower,p),(x,water+h,D))
            total += 1
        u = profile['red_u']
        if u is not None:
            x, h = width*(u-0.5), sample(profile,u)
            check(project(lower,thread(x,h)),(x,water+h,D))
        print(profile['name'], 'red anchor height:', None if u is None else round(h,4))
    print(f'PASS | {total} samples | {2*total} projected points | 3 reference cases')
    print('Scope: coordinates only. No renderer, gesture, stereoscopy or performance test.')


if __name__ == '__main__':
    run()
