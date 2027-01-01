-- The music of the radio on the home page. The id is also the file name. The owner chooses the order.
CREATE TABLE music (
    id       uuid    PRIMARY KEY,
    name     text    NOT NULL,
    seconds  integer NOT NULL,
    position integer NOT NULL
);
