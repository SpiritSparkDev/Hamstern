#!/usr/bin/env python3
"""Wandelt Tabler-Icons (outline, MIT) in Android-VectorDrawables um.

Aufruf: npm pack @tabler/icons && tar xzf tabler-icons-*.tgz
        tools/tabler_to_vector.py package/icons/outline app/src/main/res/drawable
"""
import pathlib
import re
import sys

ICONS = """apple carrot bread bowl-spoon soup meat fish milk cheese egg snowflake bottle cookie candy ice-cream
spray bath toilet-paper wash-machine device-laptop shirt paw pepper coffee beer glass-full droplet diaper
plant-2 leaf pig pizza bulb battery-2 shoe tools-kitchen-2 pill cake wheat sausage headphones hanger
dental trash package plus check arrow-left chevron-right arrow-up arrow-down filter barcode basket
list-check settings pencil dots-vertical map-pin building-store route eye eye-off download upload flag
arrow-back-up circle-check bone robot list-details search arrows-sort layout-list
cherry lemon melon avocado mushroom salad nut baguette egg-fried burger salt teapot mug glass-champagne
glass-cocktail shopping-bag paper-bag bucket wiper cooker microwave blender fridge grill candle flame
lamp armchair bed window brush perfume razor-electric bandage vaccine-bottle eyeglass heart baby-bottle
baby-carriage horse-toy lego puzzle backpack jacket sock tie umbrella needle-thread yarn device-tv
device-gamepad printer plug clock notebook book mail scissors hammer tool bolt paint ruler-2 ladder key
shovel garden-cart seedling flower cactus tree bug dog cat dog-bowl fish-bone gift balloon confetti
christmas-tree cards music ball-football trophy bike car gas-station tent sun star""".split()

src, dst = map(pathlib.Path, sys.argv[1:3])
for name in ICONS:
    svg = (src / f"{name}.svg").read_text()
    paths = [d for d in re.findall(r'<path d="([^"]+)"', svg)]
    out = ['<vector xmlns:android="http://schemas.android.com/apk/res/android"',
           '    android:width="24dp" android:height="24dp"',
           '    android:viewportWidth="24" android:viewportHeight="24">']
    for d in paths:
        out += ['    <path', f'        android:pathData="{d}"', '        android:strokeColor="#FF000000"',
                '        android:strokeWidth="2"', '        android:strokeLineCap="round"',
                '        android:strokeLineJoin="round" />']
    out.append("</vector>\n")
    (dst / f"ic_{name.replace('-', '_')}.xml").write_text("\n".join(out))
