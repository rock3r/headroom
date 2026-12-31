"""Pack Google Sans Flex glyphs into one indexed, 4-bit coverage atlas."""
import struct
from PIL import Image, ImageDraw, ImageFont

path = "../core/designsystem/src/main/res/font/google_sans_flex.ttf"
fonts = [(25,610),(22,480),(18,650),(44,660),(150,660),(119,660)]
index = bytearray(len(fonts)*96*12)
pixels = bytearray()
for slot,(size,weight) in enumerate(fonts):
    font = ImageFont.truetype(path,size)
    axes = [a["default"] for a in font.get_variation_axes()]
    axes[:3] = [min(144,size),95 if slot>=4 else 100,weight]
    font.set_variation_by_axes(axes)
    for code in range(32,128):
        c = chr(code)
        if slot>=3 and c not in "0123456789-%":
            continue
        x,y,r,b = font.getbbox(c,anchor="ls")
        w,h = r-x,b-y
        struct.pack_into("<IbbBBBBxx",index,(slot*96+code-32)*12,len(index)+len(pixels),x,y,w,h,round(font.getlength(c)),0)
        if w and h:
            im = Image.new("L",(w,h))
            ImageDraw.Draw(im).text((-x,-y),c,255,font=font,anchor="ls")
            pixels.extend(v>>4 for v in im.tobytes())
with open("firmware/faces.bin","wb") as f:
    f.write(index+pixels)
