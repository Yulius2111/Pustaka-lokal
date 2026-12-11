const React = require('react');
const { MainNavBars } = require('stremio/components');
const { default: OfflineList } = require('./OfflineList');
const styles = require('./styles');

const Library = () => (
    <MainNavBars className={styles['library-container']} route={'library'}>
        <div style={{ height: '100%', overflowY: 'auto' }}><OfflineList /></div>
    </MainNavBars>
);

module.exports = Library;
