// libass, which draws styled subtitles, has no font in a browser unless the film carries one. In
// KitePlayer 0.4.0 such subtitles stay invisible. This refuses a track without a font, and
// KitePlayer then draws it with the fonts of the browser and simpler styling, until the next room.
import createLibass from './player/kiteass-module.mjs';

export default async () => {
    const libass = await createLibass();
    const withFont = new Set();
    const { _kass_add_font: addFont, _kass_close: close } = libass;
    libass._kass_add_font = (self, ...rest) => { withFont.add(self); return addFont(self, ...rest); };
    libass._kass_close = (self) => { withFont.delete(self); return close(self); };
    for (const name of ['_kass_open_track', '_kass_open_document']) {
        const openTrack = libass[name];
        libass[name] = (self, script, size) => {
            const text = new TextDecoder().decode(libass.HEAPU8.slice(script, script + size));
            if (!withFont.has(self) && !text.includes('[Fonts]')) throw new Error('The track has no font');
            return openTrack(self, script, size);
        };
    }
    return libass;
};
