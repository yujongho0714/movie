package kr.jungdo.video;

import de.sciss.jump3r.mp3.BRHist;
import de.sciss.jump3r.mp3.BitStream;
import de.sciss.jump3r.mp3.GainAnalysis;
import de.sciss.jump3r.mp3.GetAudio;
import de.sciss.jump3r.mp3.ID3Tag;
import de.sciss.jump3r.mp3.Lame;
import de.sciss.jump3r.mp3.LameGlobalFlags;
import de.sciss.jump3r.mp3.MPEGMode;
import de.sciss.jump3r.mp3.Parse;
import de.sciss.jump3r.mp3.Presets;
import de.sciss.jump3r.mp3.Quantize;
import de.sciss.jump3r.mp3.QuantizePVT;
import de.sciss.jump3r.mp3.Reservoir;
import de.sciss.jump3r.mp3.Takehiro;
import de.sciss.jump3r.mp3.VBRTag;
import de.sciss.jump3r.mp3.Version;
import de.sciss.jump3r.mpg.Common;
import de.sciss.jump3r.mpg.Interface;
import de.sciss.jump3r.mpg.MPGLib;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 12/19 mp3 만들기 (자바로 옮긴 LAME 'jump3r' 사용 — 폰에 mp3 만드는 기능이 없어서).
 * 16비트 PCM 을 넣으면 mp3 바이트를 out 에 씀.
 */
public final class Mp3Enc {
    private final Lame lame = new Lame();
    private final LameGlobalFlags gfp;
    private final int ch;
    private final OutputStream out;
    private byte[] buf = new byte[1 << 16];

    public Mp3Enc(int channels, int sampleRate, int kbps, OutputStream out) {
        this.ch = Math.max(1, Math.min(2, channels));
        this.out = out;
        GetAudio gaud = new GetAudio(); GainAnalysis ga = new GainAnalysis(); BitStream bs = new BitStream();
        Presets p = new Presets(); QuantizePVT qupvt = new QuantizePVT(); Quantize qu = new Quantize();
        VBRTag vbr = new VBRTag(); Version ver = new Version(); ID3Tag id3 = new ID3Tag(); Reservoir rv = new Reservoir();
        Takehiro tak = new Takehiro(); Parse parse = new Parse(); new BRHist();
        MPGLib mpg = new MPGLib(); Interface intf = new Interface(); Common common = new Common();
        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg);
        bs.setModules(ga, mpg, ver, vbr);
        id3.setModules(bs, ver);
        p.setModules(lame);
        qu.setModules(bs, rv, qupvt, tak);
        qupvt.setModules(tak, rv, lame.enc.psy);
        rv.setModules(bs);
        tak.setModules(qupvt);
        vbr.setModules(lame, bs, ver);
        gaud.setModules(parse, mpg);
        parse.setModules(ver, id3, p);
        mpg.setModules(intf, common);
        intf.setModules(vbr, common);
        gfp = lame.lame_init();
        gfp.num_channels = ch;
        gfp.in_samplerate = sampleRate;
        gfp.mode = ch == 2 ? MPEGMode.JOINT_STEREO : MPEGMode.MONO;
        gfp.brate = kbps;
        gfp.quality = 5;
        id3.id3tag_init(gfp);
        gfp.write_id3tag_automatic = false;
        gfp.findReplayGain = false;
        int rc = lame.lame_init_params(gfp);
        if (rc < 0) throw new IllegalArgumentException("mp3 설정 오류 " + rc);
    }

    /** 섞여 있는(L R L R …) 16비트 샘플 frames 개 */
    public void encode(short[] pcm, int frames) throws IOException {
        int[] l = new int[frames], r = new int[frames];
        for (int i = 0; i < frames; i++) {
            l[i] = pcm[i * ch] << 16;
            r[i] = ch == 2 ? pcm[i * ch + 1] << 16 : l[i];
        }
        int need = (int) (1.25 * frames) + 7200;
        if (buf.length < need) buf = new byte[need];
        int n = lame.lame_encode_buffer_int(gfp, l, r, frames, buf, 0, buf.length);
        if (n < 0) throw new IOException("mp3 만들기 오류 " + n);
        if (n > 0) out.write(buf, 0, n);
    }

    public void finish() throws IOException {
        if (buf.length < 7200) buf = new byte[7200];
        int n = lame.lame_encode_flush(gfp, buf, 0, buf.length);
        if (n > 0) out.write(buf, 0, n);
        lame.lame_close(gfp);
    }
}
