import React, { useCallback, useRef, useState } from 'react';
import classNames from 'classnames';
import Icon from '@stremio/stremio-icons/react';
import styles from './SwipeSave.less';

const THRESHOLD = 0.65;

type Props = {
    children: React.ReactNode,
    disabled?: boolean,
    saved?: boolean,
    label?: string,
    onSave: () => void,
};

// Geser ke kanan; lewat 65% lebar => onSave() dipanggil, lalu isi kembali ke posisi normal.
const SwipeSave = ({ children, disabled = false, saved = false, label = 'Download', onSave }: Props) => {
    const rootRef = useRef<HTMLDivElement>(null);
    const gesture = useRef({ x: 0, y: 0, id: -1, active: false, decided: false, swiping: false });
    const offsetRef = useRef(0);
    const suppressClick = useRef(false);
    const [offset, setOffset] = useState(0);
    const [dragging, setDragging] = useState(false);

    const reset = useCallback(() => {
        gesture.current.active = false;
        gesture.current.swiping = false;
        offsetRef.current = 0;
        setOffset(0);
        setDragging(false);
    }, []);

    const onPointerDown = useCallback((event: React.PointerEvent<HTMLDivElement>) => {
        if (disabled || (event.pointerType === 'mouse' && event.button !== 0)) return;
        gesture.current = { x: event.clientX, y: event.clientY, id: event.pointerId, active: true, decided: false, swiping: false };
    }, [disabled]);

    const onPointerMove = useCallback((event: React.PointerEvent<HTMLDivElement>) => {
        const g = gesture.current;
        if (!g.active || event.pointerId !== g.id) return;
        const dx = event.clientX - g.x;
        const dy = event.clientY - g.y;
        if (!g.decided) {
            if (Math.abs(dx) < 8 && Math.abs(dy) < 8) return;
            g.decided = true;
            if (dx > 0 && Math.abs(dx) > Math.abs(dy) * 1.5) {
                g.swiping = true;
                setDragging(true);
                try { rootRef.current?.setPointerCapture(event.pointerId); } catch (_) { /* tidak apa-apa */ }
            } else {
                g.active = false;
                return;
            }
        }
        if (g.swiping) {
            const width = rootRef.current?.offsetWidth || 1;
            const value = Math.min(Math.max(0, dx), width);
            offsetRef.current = value;
            setOffset(value);
        }
    }, []);

    const onPointerEnd = useCallback((event: React.PointerEvent<HTMLDivElement>) => {
        const g = gesture.current;
        if (!g.active || event.pointerId !== g.id) return;
        const swiped = g.swiping;
        const width = rootRef.current?.offsetWidth || 1;
        const passed = event.type === 'pointerup' && offsetRef.current >= width * THRESHOLD;
        if (swiped) {
            suppressClick.current = true;
            setTimeout(() => { suppressClick.current = false; }, 80);
        }
        reset();
        if (passed) onSave();
    }, [onSave, reset]);

    const onClickCapture = useCallback((event: React.MouseEvent<HTMLDivElement>) => {
        if (suppressClick.current) {
            event.preventDefault();
            event.stopPropagation();
        }
    }, []);

    const width = rootRef.current?.offsetWidth || 1;
    const armed = offset >= width * THRESHOLD;

    return (
        <div
            ref={rootRef}
            className={classNames(styles['swipe-save'], { [styles['saved']]: saved })}
            onPointerDown={onPointerDown}
            onPointerMove={onPointerMove}
            onPointerUp={onPointerEnd}
            onPointerCancel={onPointerEnd}
            onClickCapture={onClickCapture}
            onDragStart={(event) => event.preventDefault()}
        >
            {
                offset > 0 ?
                    <div className={classNames(styles['reveal'], { [styles['armed']]: armed })} style={{ width: offset }} aria-hidden={'true'}>
                        <div className={styles['reveal-content']}>
                            <Icon className={styles['reveal-icon']} name={'download'} />
                            <span>{label}</span>
                        </div>
                    </div>
                    :
                    null
            }
            <div
                className={classNames(styles['front'], { [styles['dragging']]: dragging || offset > 0, [styles['settling']]: !dragging })}
                style={{ transform: `translateX(${offset}px)` }}
            >
                {children}
            </div>
        </div>
    );
};

export default SwipeSave;
