# 启动页绘制动画

`gen.py` 按官方标志 `micmask-icon-rounded.svg` 的几何生成 `app/src/main/res/drawable/splash_anim.xml`（AnimatedVectorDrawable，Android 12+ 启动页用），结束帧与标志一致。时间轴写在 gen.py「时间轴」一节（毫秒，总长 1000）。

    pip install svgpathtools resvg-py pillow
    python3 tools/splash_anim/gen.py          # 写 splash_anim.xml

预览：`from gen import png; png(500).save('f.png')` 渲染第 500 ms 的画面。
改了标志几何（SVG）时，同步改 gen.py 顶部的路径常量，并重新导出 drawable-nodpi/splash_icon.png（Android 11 及以下的静态启动图标，1152×1152，图标居中占 60%）。
