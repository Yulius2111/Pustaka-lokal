import React from 'react';
import OfflineView from './offline/OfflineView';
import styles from './UnduhanList.less';

// Pembatas error: kalau fitur eksperimen ini bermasalah, hanya tab Offline yang terdampak.
class OfflineBoundary extends React.Component<{ children: React.ReactNode }, { failed: boolean }> {
    state = { failed: false };

    static getDerivedStateFromError() {
        return { failed: true };
    }

    render() {
        return this.state.failed ?
            <div className={styles['empty']}>Tab Offline (eksperimen) gagal dimuat. Bagian lain tetap normal.</div>
            :
            this.props.children;
    }
}

const OfflineList = () => (
    <OfflineBoundary>
        <OfflineView />
    </OfflineBoundary>
);

export default OfflineList;
