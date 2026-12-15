#!/usr/bin/env python3
"""Render the screensaver page's style pictures ahead of time.

The aerial picture is an original scene made here from noise: a snow range above a sea of cloud at dawn. It stands
for the aerial videos without shipping a frame of them. The flip clock pictures are the real clocks, captured from
a debug build on a 1920x1080 screen. Two of them show the date, so those are captured in Chinese as well:

    adb shell am start -S -n com.gentv.tv/.FlipClockFixtureActivity --ei case N --es to 10:09:36      # N = 1..4
    adb exec-out screencap -p > CAPTURES/en/clockN.png      # and, with the TV in Chinese, CAPTURES/zh/clock1..2.png

    python3 tools/make_screensaver_covers.py [CAPTURES]

Without CAPTURES only the aerial picture is made. Requires Pillow, NumPy and SciPy.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image
from scipy.ndimage import gaussian_filter, map_coordinates

RES = Path(__file__).resolve().parent.parent / 'launcher/app/src/main/res'
W, H = 960, 540                         # the page shows it about 1050 px wide on a 1080p screen
CLOCKS = ('graphite', 'glacier', 'porcelain', 'morning')
DATED = CLOCKS[:2]
N = 2048                                # side of the tiling height map
SUN = np.array([.62, .20, .76]) / np.linalg.norm([.62, .20, .76])


def gradient_noise(freq, seed):
    angle = np.random.default_rng(seed).random((freq, freq)) * 2 * np.pi
    gx, gy = np.cos(angle), np.sin(angle)
    cell = np.arange(N) * freq / N
    index = cell.astype(int)
    t = cell - index
    ease = t * t * t * (t * (t * 6 - 15) + 10)
    tx, ty = np.meshgrid(t, t)
    ix, iy = np.meshgrid(index, index)
    ux, uy = np.meshgrid(ease, ease)

    def corner(a, b):
        at = (iy + b) % freq, (ix + a) % freq
        return gx[at] * (tx - a) + gy[at] * (ty - b)
    top = corner(0, 0) * (1 - ux) + corner(1, 0) * ux
    bottom = corner(0, 1) * (1 - ux) + corner(1, 1) * ux
    return (top * (1 - uy) + bottom * uy) * 1.5


def spectral_noise(beta, seed, low):
    random = np.random.default_rng(seed)
    k = np.hypot(np.fft.fftfreq(N)[:, None], np.fft.rfftfreq(N)[None])
    k[0, 0] = 1
    amplitude = k ** (-beta / 2)
    amplitude[k * N < low] = 0
    field = np.fft.irfft2(amplitude * np.exp(2j * np.pi * random.random(k.shape)), s=(N, N))
    return field / field.std()


def sample(field, z, x):
    return map_coordinates(field, [z % N, x % N], order=1, mode='wrap')


def terrain(warp):
    """Ridged noise: each octave is strongest along the ridges of the one before."""
    height, weight, amplitude, freq = np.zeros((N, N)), np.ones((N, N)), 1., 5
    for octave in range(8):
        if freq > N // 3:
            break
        ridge = (1 - np.abs(gradient_noise(freq, 100 + octave))).clip(0, 1) ** 2.4
        height += amplitude * ridge * weight
        weight, amplitude, freq = np.clip(ridge * 1.6, 0, 1), amplitude * .5, int(freq * 2.07)
    height = warp(height)
    height = (height - height.min()) / (height.max() - height.min())
    height = gaussian_filter(height, .9) ** 1.12
    return height * (.55 + .45 * (gradient_noise(3, 55) + .7).clip(0, 1.3)) * 235


def surface(height):
    """Snow, rock and pines under a low warm sun and a blue sky, with cast shadows."""
    gy, gx = np.gradient(height)
    normal = np.dstack([-gx, np.ones_like(gx), -gy])
    normal /= np.linalg.norm(normal, axis=2, keepdims=True)
    diffuse = (normal[..., 0] * SUN[0] + normal[..., 1] * SUN[1] + normal[..., 2] * SUN[2]).clip(0, 1)
    flat = np.hypot(SUN[0], SUN[2])
    blocker = np.full((N, N), -1e9)
    for d in range(2, 420, 4):
        shift = -int(round(d * SUN[2] / flat)), -int(round(d * SUN[0] / flat))
        blocker = np.maximum(blocker, np.roll(height, shift, (0, 1)) - d * SUN[1] / flat)
    shadow = gaussian_filter(1 / (1 + np.exp(((blocker - height) / 2.5).clip(-60, 60))), .8)
    fine = spectral_noise(1.2, 9, 30)
    up = normal[..., 1]
    snow = 1 / (1 + np.exp(-((height - 112 + fine * 9) / 11 + (up - .62) * 16)))[..., None]
    pine = 1 / (1 + np.exp((height - 86 + fine * 7) / 8))[..., None]
    albedo = np.array([.20, .17, .17]) * (1 + .25 * fine[..., None].clip(-2, 2))
    albedo = albedo * (1 - pine) + np.array([.055, .075, .07]) * pine
    albedo = albedo * (1 - snow) + np.array([.86, .88, .95]) * (1 + .05 * fine[..., None].clip(-2, 2)) * snow
    open_sky = np.clip(.55 + (height - gaussian_filter(height, 22)) / 70, .25, 1.15)[..., None]
    return albedo * (np.array([5.2, 2.7, 1.35]) * (diffuse * shadow)[..., None]
                     + np.array([.23, .34, .58]) * open_sky * (.6 + .4 * up[..., None]))


def aerial():
    w, h = W * 2, H * 2
    yy, xx = np.mgrid[0:N, 0:N].astype(float)
    warp_x = gradient_noise(6, 1) * 70 + gradient_noise(17, 5) * 18
    warp_y = gradient_noise(6, 2) * 70 + gradient_noise(17, 6) * 18

    def warp(field):
        return map_coordinates(field, [(yy + warp_y) % N, (xx + warp_x) % N], order=1, mode='wrap')
    height = terrain(warp)
    lit = surface(height)
    cloud = gaussian_filter(warp(spectral_noise(2.6, 31, 4)), 2)

    eye_x, eye_y, eye_z = 1000., 228., 800.
    horizon, focal = .27 * h, 1.15 * w
    px = (np.arange(w) - w / 2) / focal
    sun_x = SUN[0] / SUN[2] * .62
    x, y = np.meshgrid(px, (horizon - np.arange(h)) / focal)
    rise = (y / .17).clip(0, 1)[..., None]
    image = np.array([1.35, .62, .36]) * (1 - rise) ** 2 + np.array([.16, .27, .55]) * (1 - (1 - rise) ** 2)
    glow = np.hypot((x - sun_x) * .8, (y - .045) * 1.6)
    image += np.array([1.6, .85, .38]) * np.exp(-(glow / .16) ** 1.2)[..., None] * .9
    cirrus = warp(spectral_noise(3.1, 77, 3))[:h, :w]
    cirrus = map_coordinates(cirrus, [np.clip(y * 2600, 0, h - 1), np.tile(np.arange(w), (h, 1))], order=1)
    # Nothing at the horizon itself, where one row of the noise would be stretched into streaks.
    cirrus = (np.clip((cirrus - .1) * .5, 0, 1) * np.clip((y - .035) / .05, 0, 1))[..., None]
    image = image * (1 - cirrus * .35) + np.array([1.5, .86, .62]) * cirrus * .35

    sunward = np.exp(-((px - sun_x) / .30) ** 2)[:, None]
    haze = np.array([.36, .43, .66]) * (1 - sunward) + np.array([1.35, .70, .46]) * sunward
    skyline = np.full(w, float(h))
    z = 95.
    while z < 1700:             # nearest first; a column only fills what is still above its skyline
        wx, wz = eye_x + px * z, np.full(w, eye_z + z)
        ground = sample(height, wz, wx) * (1 + .15 * min(z / 900, 1))
        sea = 80 + 7 * sample(cloud, wz, wx)
        row = horizon + (eye_y - np.maximum(ground, sea)) / z * focal
        colour = np.stack([sample(lit[..., c], wz, wx) for c in range(3)], 1)
        mist = np.clip((sea + 16 - ground) / 22, 0, 1)[:, None]
        mist = mist * mist * (3 - 2 * mist)
        shade = .82 + .16 * sample(cloud, wz * 2.3 + z * .2, wx * 1.7)[:, None]
        colour = colour * (1 - mist) + haze * shade * np.array([.88, .92, 1.02]) * mist
        far = 1 - np.exp(-(z / 1050) ** 1.7)
        colour = colour * (1 - far) + haze * 1.02 * far
        for column in np.nonzero(row < skyline)[0]:
            top, bottom = max(0, int(np.ceil(row[column]))), min(h, int(np.ceil(skyline[column])))
            image[top:bottom, column] = colour[column]
        skyline = np.minimum(skyline, row)
        z += max(.12, z * .0007)

    image += gaussian_filter((image - 1).clip(0, 3), (40, 40, 0)) * .6
    # The saver's clock sits lower left: settle that corner a little.
    image *= (1 - .34 * np.clip((np.arange(h) / h - .5) / .5, 0, 1) ** 1.5)[:, None, None]
    image = image * .46
    image = image * (2.51 * image + .03) / (image * (2.43 * image + .59) + .14)
    pixels = (image.clip(0, 1) ** (1 / 2.2) * 255).round().astype('uint8')
    return Image.fromarray(pixels).resize((W, H), Image.LANCZOS)


def save(image, name, folder='drawable-nodpi'):
    target = RES / folder / ('screensaver_%s.webp' % name)
    target.parent.mkdir(exist_ok=True)
    image.save(target, 'WEBP', quality=86, method=6)
    print('%s/%s  %d bytes' % (folder, target.name, target.stat().st_size))


def main():
    if len(sys.argv) > 2:
        sys.exit(__doc__)
    if len(sys.argv) == 2:
        for language, folder, names in (('en', 'drawable-nodpi', CLOCKS), ('zh', 'drawable-zh-nodpi', DATED)):
            for number, name in enumerate(names, 1):
                with Image.open(Path(sys.argv[1]) / language / ('clock%d.png' % number)) as capture:
                    save(capture.convert('RGB').resize((W, H), Image.LANCZOS), 'clock_' + name, folder)
    save(aerial(), 'aerial')


if __name__ == '__main__':
    main()
