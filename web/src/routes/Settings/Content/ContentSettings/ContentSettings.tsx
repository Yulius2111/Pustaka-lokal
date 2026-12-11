// Copyright (C) 2017-2025 Smart code 203358507

import React from 'react';
import { SortableList } from 'stremio/components';
import { useContentSettings } from 'stremio/common';
import styles from './ContentSettings.less';

type Props = {
    ctx: Ctx;
};

const ContentSettings = ({ ctx }: Props) => {
    const { updatePosition, updateVisibility, updateTitle, settings } = useContentSettings({
        contentSettings: ctx.contentSettings || [],
        variant: 'ctx',
    });

    return (
        <div className={styles['content-settings']}>
            <SortableList
                className={styles['categories-content']}
                items={settings}
                onPositionChanged={updatePosition}
                onActiveChanged={updateVisibility}
                onLabelChanged={updateTitle}
            />
        </div>
    );
};

export default ContentSettings;
