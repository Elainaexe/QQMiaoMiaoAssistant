"""Extend straight RGB under transparent edge pixels before H.264 chroma subsampling.

Uses only the standard library. Visible pixels and every alpha value stay unchanged.
Four pixels cover the sampling footprint at the boundary without filling the entire canvas.
"""
from collections import deque
import json
from pathlib import Path
import subprocess
import tempfile


def bleed_rgba(frame, width, height, radius=4):
    if width <= 0 or height <= 0 or len(frame) != width * height * 4 or radius < 0:
        raise ValueError("Invalid RGBA frame or bleed radius")
    if radius == 0:
        return frame
    alpha = frame[3::4]
    known = bytearray(bool(value) for value in alpha)
    output = bytearray(frame)
    pixels = memoryview(output)
    pending = deque()

    def neighbours(index):
        x = index % width
        if x:
            yield index - 1
        if x + 1 < width:
            yield index + 1
        if index >= width:
            yield index - width
        if index + width < width * height:
            yield index + width

    # Only the visible boundary seeds expansion. Never propagate across a wrapped row.
    for index, value in enumerate(alpha):
        if value and any(not alpha[other] for other in neighbours(index)):
            pending.append((index, 0))
    while pending:
        index, distance = pending.popleft()
        if distance >= radius:
            continue
        color = pixels[index * 4:index * 4 + 3]
        for other in neighbours(index):
            if not known[other]:
                known[other] = 1
                pixels[other * 4:other * 4 + 3] = color
                pending.append((other, distance + 1))
    return output


def read_frame(stream, size):
    frame = bytearray()
    while len(frame) < size:
        part = stream.read(size - len(frame))
        if not part:
            if frame:
                raise ValueError("Truncated raw RGBA frame")
            return None
        frame.extend(part)
    return frame


def convert_video(source, target, ffmpeg, width=640, height=360, fps=24):
    ffmpeg_path = Path(ffmpeg)
    ffprobe = str(ffmpeg_path.with_name("ffprobe" + ffmpeg_path.suffix))
    metadata = json.loads(subprocess.run([
        ffprobe, "-v", "error", "-select_streams", "v:0", "-show_entries",
        "stream=width,height,avg_frame_rate", "-of", "json", str(source)
    ], capture_output=True, check=True, timeout=30).stdout)["streams"][0]
    numerator, denominator = map(int, metadata["avg_frame_rate"].split("/"))
    if (metadata["width"], metadata["height"]) != (width, height) or numerator != fps * denominator or not denominator:
        raise ValueError("Expected original 640x360/24fps video; refusing to rescale or change timing")
    # Stream one frame at a time; do not buffer an entire clip or copy media at app runtime.
    with tempfile.TemporaryFile() as errors:
        decoder = subprocess.Popen([
            ffmpeg, "-nostdin", "-hide_banner", "-loglevel", "error", "-threads", "1",
            "-c:v", "libvpx-vp9", "-i", str(source), "-an", "-threads", "1",
            "-f", "rawvideo", "-pix_fmt", "rgba", "-"
        ], stdout=subprocess.PIPE, stderr=errors)
        encoder = None
        try:
            encoder = subprocess.Popen([
                ffmpeg, "-nostdin", "-y", "-hide_banner", "-loglevel", "error",
                "-f", "rawvideo", "-pix_fmt", "rgba", "-s", f"{width}x{height}",
                "-r", str(fps), "-i", "-", "-filter_complex_threads", "1", "-filter_complex",
                "[0:v]split[c][a];[c]format=yuv420p[rgb];"
                "[a]alphaextract,format=yuv420p[alpha];[rgb][alpha]hstack=inputs=2[v]",
                "-map", "[v]", "-an", "-c:v", "libx264", "-threads", "2",
                "-preset", "medium", "-crf", "18", "-tune", "animation",
                "-profile:v", "baseline", "-level", "3.1", "-pix_fmt", "yuv420p",
                "-g", str(fps), "-keyint_min", str(fps), "-sc_threshold", "0",
                "-movflags", "+faststart", str(target)
            ], stdin=subprocess.PIPE, stderr=errors)
            frames = 0
            while (frame := read_frame(decoder.stdout, width * height * 4)) is not None:
                encoder.stdin.write(bleed_rgba(frame, width, height))
                frames += 1
            encoder.stdin.close()
            decode_exit = decoder.wait(timeout=30)
            encode_exit = encoder.wait(timeout=60)
            if decode_exit or encode_exit or not frames:
                raise RuntimeError("Video conversion failed or contained no frames")
        except Exception as error:
            errors.seek(0)
            details = errors.read().decode("utf-8", errors="replace")[-4000:]
            raise RuntimeError(f"Cannot convert {source}: {error}\n{details}") from error
        finally:
            for process in (decoder, encoder):
                if process is not None:
                    if process.poll() is None:
                        process.kill()
                    process.wait()
                    if process.stdin is not None:
                        try:
                            process.stdin.close()
                        except BrokenPipeError:
                            pass
                    if process.stdout is not None:
                        process.stdout.close()
