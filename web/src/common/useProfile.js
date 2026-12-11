// Copyright (C) 2017-2023 Smart code 203358507

const useModelState = require('stremio/common/useModelState');

const map = (ctx) => ({
    ...ctx.profile,
    // V3: fitur Content (urutan katalog + filter stream) selalu aktif, tidak bergantung flag akun
    features: {
        ...(ctx.profile.features || {}),
        catalogWeights: true,
        streamPresets: true
    },
    settings: {
        ...ctx.profile.settings,
        streamingServerWarningDismissed: new Date(
            typeof ctx.profile.settings.streamingServerWarningDismissed === 'string' ?
                ctx.profile.settings.streamingServerWarningDismissed
                :
                NaN
        )
    }
});

const useProfile = () => {
    return useModelState({ model: 'ctx', map });
};

module.exports = useProfile;
