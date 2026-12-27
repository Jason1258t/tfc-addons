"""Optional Pillow contact sheet for atlas pairs or existing renders."""


def contact_sheet(pairs, output):
    try:
        from PIL import Image, ImageChops, ImageDraw, ImageFont
    except ImportError as exc:
        raise ValueError('Contact sheets require Pillow >= 10.1 (see art-common/README.md)') from exc

    tile, gap, stride = 256, 20, 318
    canvas = Image.new('RGB', (3 * tile + 4 * gap, 48 + stride * len(pairs)), '#171d26')
    draw = ImageDraw.Draw(canvas)
    label = ImageFont.load_default(size=16)
    detail = ImageFont.load_default(size=14)
    for i, title in enumerate(('BEFORE', 'AFTER', 'CHANGED PIXELS')):
        draw.text((gap + i * (tile + gap), 18), title, font=label, fill='#b9ccdf')

    def tile_image(image, x, y):
        # Integer enlargement keeps the texel grid aligned.
        scale = tile / max(image.size)
        if scale >= 1:
            scale = int(scale)
        size = tuple(max(1, round(d * scale)) for d in image.size)
        image = image.resize(size, Image.Resampling.NEAREST)
        canvas.paste(image, (x + (tile - size[0]) // 2, y + (tile - size[1]) // 2), image)

    background = Image.new('RGB', (tile, tile), '#343d48')
    squares = ImageDraw.Draw(background)
    for y in range(0, tile, 16):
        for x in range(y % 32, tile, 32):
            squares.rectangle((x, y, x + 15, y + 15), fill='#414c58')

    for row, (name, before, after) in enumerate(pairs):
        y = 52 + stride * row
        with Image.open(before) as a, Image.open(after) as b:
            left, right = a.convert('RGBA'), b.convert('RGBA')
        if draw.textlength(name, font=label) > 2 * tile:
            name = name[:24] + ' ... ' + name[-24:]
            while draw.textlength(name, font=label) > 2 * tile:
                name = name[1:-1]
        draw.text((gap, y), name, font=label, fill='#ffffff')
        x = gap + 2 * (tile + gap)
        if left.size == right.size:
            channels = ImageChops.difference(left, right).split()
            mask = channels[0]
            for channel in channels[1:]:
                mask = ImageChops.lighter(mask, channel)
            changed = left.width * left.height - mask.histogram()[0]
            diff = Image.new('RGBA', left.size, '#1e2732')
            diff.paste('#ff765b', mask=mask.point(lambda value: 255 if value else 0))
            tile_image(diff, x, y + 30)
            status = f'{left.width} x {left.height}    /    {changed} changed'
        else:
            changed = True
            status = f'{left.width} x {left.height}  ->  {right.width} x {right.height}'
            draw.text((x, y + 140), 'Different dimensions', font=label, fill='#ff9978')
        draw.text((x, y + 2), status, font=detail, fill='#ff9978' if changed else '#72e3bd')
        for col, image in enumerate((left, right)):
            pos = gap + col * (tile + gap)
            canvas.paste(background, (pos, y + 30))
            tile_image(image, pos, y + 30)
    # A typo in the output path must never overwrite a source or a checked-in asset.
    with output.open('xb') as stream:
        canvas.save(stream, format='PNG')
